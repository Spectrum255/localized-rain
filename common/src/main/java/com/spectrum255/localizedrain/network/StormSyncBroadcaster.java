package com.spectrum255.localizedrain.network;

import com.spectrum255.localizedrain.Constants;
import com.spectrum255.localizedrain.storm.StormSyncData;
import com.spectrum255.localizedrain.storm.StormSyncSink;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * 把领域层的 {@link StormSyncData} 编码成网络包并发送；风暴领域对象只依赖 {@link StormSyncSink} 接口，
 * 不 import 任何 payload 类型。
 *
 * <p>行为基准＝源线 {@code SRC/network/StormSyncBroadcaster.java}（75 行），三条语义逐字保持：
 * <ol>
 *   <li><b>编码端同样截断</b>：{@link StormSyncPayload#MAX_STORMS} 是解码端的硬上限，编码端不截断的话
 *       超限时客户端会直接断线（源线 {@code SRC/network/StormSyncBroadcaster.java} 里
 *       {@code WARNED_OVERFLOW} 字段上方那句注释）；本类在 {@link #toPayload} 里先截断再编码。</li>
 *   <li><b>截断只警告一次，换存档重现</b>：{@link #WARNED_OVERFLOW} + {@link #resetWarnings()}，
 *       源线的复位点是 {@code SRC/Localizedrain.java} 的 {@code ServerStoppedEvent} 监听器、
 *       {@code OnDatapackSyncEvent} 监听器的 {@code getPlayer() == null} 分支（{@code /reload} 后的
 *       全量数据包重同步），以及 {@code invalidateWeatherCaches()}（由 {@code ModConfigEvent.Loading}
 *       与 {@code ModConfigEvent.Reloading} 调用），
 *       本线由 {@link LrNetwork#register()} 通过平台层的
 *       {@code onServerStopped} / {@code onDatapackSync} / {@code onConfigReload} 三个钩子挂同样三处
 *       （全局重载分支按源线口径只在 {@code player == null} 时触发）。</li>
 *   <li><b>广播逐玩家发送、逐个通道守卫</b>：源线 {@code SRC/network/StormSyncBroadcaster.java} 的
 *       {@code broadcast(ServerLevel, StormSyncData)} 遍历 {@code level.players()} 后交给
 *       {@code LocalizedrainNetwork.sendTo}，因为原版客户端没有该通道，直接发会抛
 *       {@code UnsupportedOperationException} 并<b>崩服</b>（源线该循环内的注释与
 *       {@code SRC/network/LocalizedrainNetwork.java} 里 {@code canSend(ServerPlayer, Type)} 的方法头注释）。
 *       本线对应 {@link LrNetwork#sendTo}，
 *        守卫落在平台层的 {@code hasSendChannel}。</li>
 * </ol>
 *
 * <p>本类只跑在服务端：三个方法都只调用发送侧 API，没有任何客户端引用，因此专用服务端与单人内置服
 * 均可安全加载。{@code broadcast} 只读 {@link ServerLevel#players()}，不访问区块，
 * 不触碰「采样路径不得触发区块加载」这条红线。</p>
 */
public final class StormSyncBroadcaster implements StormSyncSink {

    /** 一次快照超上限的「已警告」标记；{@link #resetWarnings()} 复位。 */
    private static final AtomicBoolean WARNED_OVERFLOW = new AtomicBoolean();

    /** 服务器停止 / 换存档 / 配置重载后复位，使新会话里再次超限时仍能被记录。 */
    public static void resetWarnings() {
        WARNED_OVERFLOW.set(false);
    }

    /** 截断告警是否已发出过（诊断与单元测试用，不改变行为）。 */
    public static boolean hasWarnedOverflow() {
        return WARNED_OVERFLOW.get();
    }

    public StormSyncBroadcaster() {
    }

    @Override
    public void broadcast(ServerLevel level, StormSyncData data) {
        if (level == null || data == null) {
            return;
        }
        StormSyncPayload payload = toPayload(data);
        for (ServerPlayer player : level.players()) {
            // 原版客户端没有该通道：不经守卫直接 send 会抛 UnsupportedOperationException 并崩服。
            LrNetwork.sendTo(player, payload);
        }
    }

    @Override
    public void sendTo(ServerPlayer player, StormSyncData data) {
        if (player == null || data == null) {
            return;
        }
        LrNetwork.sendTo(player, toPayload(data));
    }

    @Override
    public void sendHud(ServerPlayer player, StormSyncData.Hud hud) {
        if (player == null || hud == null) {
            return;
        }
        LrNetwork.sendTo(player, toHudPayload(hud));
    }

    /**
     * HUD 投影 → {@code weather_state} 包，层列表按 {@link WeatherStatePayload#MAX_LAYERS} 截断
     * （解码端硬上限，超限即断线）。与 {@link #toPayload} 一样单独成方法，只是为了让单元测试能在
     * 不起游戏、不起服的前提下验证截断语义；发送路径仍只经 {@link LrNetwork}。
     * {@code hud} 为 {@code null} 时由 {@link #sendHud} 的入口守卫拦住，本方法不再重复判空。
     */
    public static WeatherStatePayload toHudPayload(StormSyncData.Hud hud) {
        List<StormSyncData.HudLayer> layers = hud.layers();
        List<WeatherStatePayload.Layer> payloadLayers = new ArrayList<>(Math.min(layers.size(),
                WeatherStatePayload.MAX_LAYERS));
        for (int index = 0; index < layers.size() && index < WeatherStatePayload.MAX_LAYERS; index++) {
            StormSyncData.HudLayer layer = layers.get(index);
            payloadLayers.add(new WeatherStatePayload.Layer(layer.typeKey(), layer.typeId(), layer.intensity()));
        }
        return new WeatherStatePayload(hud.raining(), hud.thundering(),
                hud.typeKey(), hud.typeId(), hud.intensity(), payloadLayers);
    }

    /**
     * 领域投影 → 线上快照。超出 {@link StormSyncPayload#MAX_STORMS} 的条目按列表顺序丢弃
     * （领域层给出的顺序即服务端认为的重要性顺序），并触发一次截断告警。
     *
     * <p>暴露为 public 是为了让单元层（{@code common/src/test}）能在不起游戏、不起服的前提下
     * 验证「截断 + 只警告一次 + 复位后重现」这三条语义；发送路径本身仍只经 {@link LrNetwork}。</p>
     */
    public static StormSyncPayload toPayload(StormSyncData data) {
        List<StormSyncData.Entry> storms = data.storms();
        int size = storms.size();
        int max = StormSyncPayload.MAX_STORMS;
        if (size > max) {
            if (WARNED_OVERFLOW.compareAndSet(false, true)) {
                Constants.LOG.warn("风暴同步快照有 {} 个风暴，但客户端只接受 {} 个；已截断"
                                + "（请降低每维度自然生成/手动风暴数量）", size, max);
            }
            size = max;
        }
        List<StormSyncPayload.StormEntry> entries = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            StormSyncData.Entry entry = storms.get(index);
            entries.add(new StormSyncPayload.StormEntry(entry.id(), entry.x(), entry.z(), entry.radius(),
                    entry.velocityX(), entry.velocityZ(), entry.minY(), entry.maxY(),
                    entry.typeId(), entry.hasPrecipitation(), entry.allowsThunder(),
                    entry.rain(), entry.thunder(),
                    entry.manual(), entry.dying(), entry.dyingTicksLeft()));
        }
        return new StormSyncPayload(entries, data.isolatedMode(), data.falloffRatio(), data.active(),
                data.patchesActive());
    }
}
