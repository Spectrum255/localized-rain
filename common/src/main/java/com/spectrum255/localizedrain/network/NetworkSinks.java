package com.spectrum255.localizedrain.network;

import com.spectrum255.localizedrain.Constants;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/**
 * 网络层与「尚未移植的消费者」之间的唯一安装点：payload 已经注册、已经解码、已经切回主线程，
 * 但下游持有类（客户端缓存 / 服务端云图服务）还没进来时，数据不能凭空消失，必须
 * <b>可定位地</b>提示并计数——这就是本类存在的全部理由。
 *
 * <p>为什么需要它（不是设计趣味）：源线的接收处理器直接写客户端持有类
 * （{@code SRC/network/LocalizedrainNetwork.java} 的 {@code register(RegisterPayloadHandlersEvent)} 方法体：
 * {@code ClientWeatherTargets} / {@code ClientWeatherLayers} / {@code ClientWeatherVisuals} /
 * {@code ClientStormCache} / {@code ClientWeatherMap} / {@code ClientWeatherField}）
 * 与同方法两个 {@code playToServer} 处理器调的 {@code WeatherMapService.handleRequest/handleRefresh}）。
 * 本线这 6 个宿主类一个都没有（{@code common} 无 {@code client} 包，
 * {@code weather/} 只有 BuiltinPresetDatapack / WeatherLayer / WeatherLightning）。
 * 若此时把处理器写成空方法或注释掉分支，就是「假装完成」；本类把缺的部分显式登记为
 * 未接线，并提供后续切片的一次性安装入口。</p>
 *
 * <p><b>生命周期口径</b>：安装是幂等的「最后一次生效」；卸载不提供，因为消费者自身的缓存清理
 * 属断线/换世界逻辑（源线在 {@code SRC/client/ClientWeatherHooks.java} 的 {@code onClientTick()}
 * 与 {@code onLoggingOut()} 两处做 {@code clear()}），
 * 由安装方负责。{@link #resetWarnings()} 由 {@link LrNetwork} 在服务端停止、配置重载与
 * {@code /reload} 全量重同步时调用，使「每通道只提示一次」的标记换存档后重现
 * （与源线 {@code StormSyncBroadcaster.resetWarnings()} 同一套语义）。</p>
 *
 * <p>线程：{@code install*} 在 mod 构造期调用；{@code deliver*} 系列由接收处理器在主线程调用
 * （见 {@link LrNetwork} 里每个 handler 的 {@code executeOnMainThread}），计数字段用
 * {@link LongAdder} 与并发集合，允许诊断读取与写入跨线程发生。{@code deliver*} 之所以是
 * {@code public}：一是 {@code /lr} 一类诊断要能在不装消费者的情况下自检通路，二是单元测试
 * （{@code common/src/test/…/gates/NetworkBridgeGatesTest.java}）必须能在不起游戏、不起服的前提下
 * 验证「未安装→计数+告警、安装→派发」。正常调用方仍只有 {@link LrNetwork} 的处理器，
 * 领域切片应当实现 {@link ClientInbound} / {@link ServerQuery} 后调 {@code install*}，不要直接调
 * {@code deliver*} 绕开注册与守卫。</p>
 */
public final class NetworkSinks {

    /**
     * 客户端入站消费者。方法粒度＝源线各接收处理器的真实副作用，一一对应：
     * <ul>
     *   <li>{@link #onWeatherState} ← 源线 {@code SRC/network/LocalizedrainNetwork.java} 的
     *       {@code register(...)} 里 {@code WeatherStatePayload} 处理器尾两条
     *       （{@code ClientWeatherLayers.set(payload.layers())} + {@code ClientWeatherVisuals.refresh(...)}；
     *       {@code ClientWeatherTargets.set(...)} 已由 {@link LrNetwork} 直接完成，本方法是「除此之外」的部分）；</li>
     *   <li>{@link #onStormSync} ← 同方法里 {@code StormSyncPayload} 处理器（{@code ClientStormCache.accept} 加
     *       「active / patchesActive 变化时清 {@code ClientWeatherField} 与 {@code ClientWeatherMap}」，
     *       该判断需要旧值，因此整包交给实现方，网络层不代为缓存）；</li>
     *   <li>{@link #onWeatherMap} ← 同方法里 {@code WeatherMapPayload} 处理器（{@code ClientWeatherMap.accept}）；</li>
     *   <li>{@link #onWeatherMapDelta} ← 同方法里 {@code WeatherMapDeltaPayload} 处理器
     *       （{@code ClientWeatherMap.acceptDelta}）；</li>
     *   <li>{@link #onWeatherField} ← 同方法里 {@code WeatherFieldPayload} 处理器
     *       （{@code ClientWeatherField.accept}）。</li>
     * </ul>
     */
    public interface ClientInbound {
        void onWeatherState(WeatherStatePayload payload);

        void onStormSync(StormSyncPayload payload);

        void onWeatherMap(WeatherMapPayload payload);

        void onWeatherMapDelta(WeatherMapDeltaPayload payload);

        void onWeatherField(WeatherFieldPayload payload);
    }

    /**
     * 服务端侧「客户端请求」消费者。
     *
     * <p>{@link #onMapRequest} ← 源线 {@code SRC/network/LocalizedrainNetwork.java} 的
     * {@code register(...)} 里 {@code WeatherMapRequestPayload} 那个 {@code playToServer} 处理器
     * （{@code WeatherMapService.handleRequest(player)}，打开云图界面时的一次性全量快照）；
     * {@link #onMapRefresh} ← 同方法里 {@code WeatherMapRefreshPayload} 处理器
     * （{@code WeatherMapService.handleRefresh(player)}，
     * 客户端加载新区块时的按需增量）。两者的限流与「只回附近数据」都在实现方，
     * 网络层不实现任何节流（避免与未移植的服务层重复计数）。</p>
     */
    public interface ServerQuery {
        void onMapRequest(ServerPlayer player);

        void onMapRefresh(ServerPlayer player);
    }

    private static volatile ClientInbound clientInbound;
    private static volatile ServerQuery serverQuery;

    /** 已提示过「无消费者」的通道，每通道一次；{@link #resetWarnings()} 清空。 */
    private static final Set<Identifier> WARNED = ConcurrentHashMap.newKeySet();
    /** 各通道被丢弃的次数，供诊断命令与单元测试读取。 */
    private static final Map<Identifier, LongAdder> DROPPED = new ConcurrentHashMap<>();

    private NetworkSinks() {
    }

    // ---------------------------------------------------------------------------------------------
    // 安装点
    // ---------------------------------------------------------------------------------------------

    /** 客户端渲染/HUD 切片在客户端初始化阶段调用一次。传 {@code null} 视为编程错误，忽略并报错。 */
    public static void installClientInbound(ClientInbound sink) {
        if (sink == null) {
            Constants.LOG.error("installClientInbound(null)：客户端入站消费者不能为空，保留原安装状态");
            return;
        }
        clientInbound = sink;
        Constants.LOG.info("已安装客户端入站网络消费者：{}", sink.getClass().getName());
    }

    /** 服务端云图/天气服务切片在 mod 构造期调用一次。传 {@code null} 同上。 */
    public static void installServerQuery(ServerQuery sink) {
        if (sink == null) {
            Constants.LOG.error("installServerQuery(null)：服务端请求消费者不能为空，保留原安装状态");
            return;
        }
        serverQuery = sink;
        Constants.LOG.info("已安装服务端云图请求消费者：{}", sink.getClass().getName());
    }

    public static boolean hasClientInbound() {
        return clientInbound != null;
    }

    public static boolean hasServerQuery() {
        return serverQuery != null;
    }

    // ---------------------------------------------------------------------------------------------
    // 派发（只由 LrNetwork 的接收处理器调用）
    // ---------------------------------------------------------------------------------------------

    public static boolean deliverWeatherState(WeatherStatePayload payload) {
        ClientInbound sink = clientInbound;
        if (sink == null) {
            return dropped(WeatherStatePayload.TYPE.id(), "ClientInbound");
        }
        sink.onWeatherState(payload);
        return true;
    }

    public static boolean deliverStormSync(StormSyncPayload payload) {
        ClientInbound sink = clientInbound;
        if (sink == null) {
            return dropped(StormSyncPayload.TYPE.id(), "ClientInbound");
        }
        sink.onStormSync(payload);
        return true;
    }

    public static boolean deliverWeatherMap(WeatherMapPayload payload) {
        ClientInbound sink = clientInbound;
        if (sink == null) {
            return dropped(WeatherMapPayload.TYPE.id(), "ClientInbound");
        }
        sink.onWeatherMap(payload);
        return true;
    }

    public static boolean deliverWeatherMapDelta(WeatherMapDeltaPayload payload) {
        ClientInbound sink = clientInbound;
        if (sink == null) {
            return dropped(WeatherMapDeltaPayload.TYPE.id(), "ClientInbound");
        }
        sink.onWeatherMapDelta(payload);
        return true;
    }

    public static boolean deliverWeatherField(WeatherFieldPayload payload) {
        ClientInbound sink = clientInbound;
        if (sink == null) {
            return dropped(WeatherFieldPayload.TYPE.id(), "ClientInbound");
        }
        sink.onWeatherField(payload);
        return true;
    }

    public static boolean deliverMapRequest(ServerPlayer player) {
        ServerQuery sink = serverQuery;
        if (sink == null) {
            return dropped(WeatherMapRequestPayload.TYPE.id(), "ServerQuery");
        }
        sink.onMapRequest(player);
        return true;
    }

    public static boolean deliverMapRefresh(ServerPlayer player) {
        ServerQuery sink = serverQuery;
        if (sink == null) {
            return dropped(WeatherMapRefreshPayload.TYPE.id(), "ServerQuery");
        }
        sink.onMapRefresh(player);
        return true;
    }

    /**
     * 「解码成功但无人消费」：计数 + 每通道一次可定位告警。
     * 这里不抛异常——坏的不是包，是本线尚未移植完的消费者；崩溃会把移植期问题升级成可用性事故。
     *
     * @param installer 缺失的那一类消费者（{@code ClientInbound} / {@code ServerQuery}），直接给安装方法名
     */
    private static boolean dropped(Identifier channel, String installer) {
        DROPPED.computeIfAbsent(channel, key -> new LongAdder()).increment();
        if (WARNED.add(channel)) {
            Constants.LOG.warn("payload {} 已解码并派发到主线程，但缺少 {} 消费者，数据被丢弃；应由 {} "
                            + "调用 NetworkSinks.install{}(...) 安装（本条每通道只提示一次，服务端停止／配置重载／"
                            + "/reload 全量重同步后重现）",
                    channel, installer, pendingOwner(channel), installer);
        }
        return false;
    }

    /** 告警里给出「该由哪个类的对应物来装」，让日志能直接指到待接点表行。 */
    private static String pendingOwner(Identifier channel) {
        String path = channel.getPath();
        return switch (path) {
            case "weather_state" -> "客户端图层/视觉切片（源线 client/ClientWeatherLayers + ClientWeatherVisuals）";
            case "storm_sync" -> "客户端风暴缓存切片（源线 client/ClientStormCache）";
            case "weather_map", "weather_map_delta" -> "客户端云图切片（源线 client/ClientWeatherMap）";
            case "weather_field" -> "客户端天气场切片（源线 client/ClientWeatherField）";
            case "weather_map_request", "weather_map_refresh" -> "服务端云图服务切片（源线 weather/WeatherMapService）";
            default -> "后续移植切片";
        };
    }

    /** 某通道累计被丢弃的次数（无消费者）。诊断与单元测试用。 */
    public static long droppedCount(Identifier channel) {
        LongAdder adder = DROPPED.get(channel);
        return adder == null ? 0L : adder.sum();
    }

    /** 全部通道的丢弃计数快照，按通道 id 字典序排序，供 {@code /lr} 一类诊断输出。 */
    public static Map<Identifier, Long> droppedSnapshot() {
        Map<Identifier, Long> snapshot = new LinkedHashMap<>();
        DROPPED.entrySet().stream()
                .sorted(Comparator.comparing(entry -> entry.getKey().toString()))
                .forEach(entry -> snapshot.put(entry.getKey(), entry.getValue().sum()));
        return Map.copyOf(snapshot);
    }

    /** 复位「每通道只提示一次」标记（计数不复位，它是累计诊断量）。 */
    public static void resetWarnings() {
        WARNED.clear();
    }
}
