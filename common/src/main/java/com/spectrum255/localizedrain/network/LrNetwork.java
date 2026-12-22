package com.spectrum255.localizedrain.network;

import com.spectrum255.localizedrain.Constants;
import com.spectrum255.localizedrain.platform.Services;
import com.spectrum255.localizedrain.platform.network.LrNetworkProtocol;
import com.spectrum255.localizedrain.platform.services.PayloadDirection;
import com.spectrum255.localizedrain.platform.services.PlayPayloadContext;
import com.spectrum255.localizedrain.storm.StormSyncSink;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

/**
 * 播放阶段 payload 的注册与发送收口，对应源线的 {@code SRC/network/LocalizedrainNetwork.java}（114 行）。
 *
 * <p><b>为什么所有注册都放在 common</b>：本线的加载器差异已被平台层吃干净
 * （{@code IPlatformHelper#registerPlayPayload} / {@code hasSendChannel} / {@code sendToPlayer} /
 * {@code sendToServer} 四个出口，两侧实现都是真调用：NeoForge 的
 * {@code NeoForgePlatformHelper#registerPlayPayload} 把动作排进 {@code pendingPayloads}，
 * 由 {@code #onRegisterPayloadHandlers} 用 {@code PayloadRegistrar#playToClient/playToServer} 冲刷、
 * 发送走 {@code PacketDistributor}；Fabric 的 {@code FabricPlatformHelper#registerPlayPayload}
 * 直接落 {@code PayloadTypeRegistry.clientboundPlay()/serverboundPlay()} 与
 * {@code ServerPlayNetworking}/{@code ClientPlayNetworking} 的 globalReceiver），
 * 因此不需要在 {@code fabric}/{@code neoforge} 里各写一份注册表——写两份反而是漂移源。
 * 两侧入口各自调用一次 {@link #register()} 即完成双端接线。</p>
 *
 * <p><b>注册时机</b>：必须在 mod 构造／mod 初始化阶段。NeoForge 的
 * {@code RegisterPayloadHandlersEvent} 是一次性窗口，{@code payloadWindowClosed} 置真后
 * {@code registerPlayPayload} 只打 error 不建通道；
 * Fabric 的 {@code PayloadTypeRegistry} 即时生效，但同样必须早于第一条连接。
 * 违反的直接后果是「有守卫的发送永远返回 false」，表现为联机静默无数据，所以这里对重复调用也报错。</p>
 *
 * <p><b>发送前守卫（对应源线 {@code canSend}）</b>：源线的注释说明得很清楚
 * （{@code SRC/network/LocalizedrainNetwork.java} 类头的 {@code optional()} 注册那段说明）——
 * 原版客户端没有该通道时，直接发会让
 * NeoForge 的 {@code NetworkRegistry.checkPacket} 抛 {@code UnsupportedOperationException}，
 * 而它发生在服务端 tick 的发送路径里，<b>整个服务器崩溃</b>而不是客户端掉线。26.3 同一条路径仍在
 * （取证面：加载器 sources jar {@code net.neoforged:neoforge:26.3.0.119} 的
 * {@code net/neoforged/neoforge/network/registration/NetworkRegistry.java}——
 * {@code checkPacket(Packet, ServerCommonPacketListener)} 与 {@code checkPacket(Packet, ClientCommonPacketListener)}
 * 两个重载各自在 {@code hasChannel} 判假后 {@code throw new UnsupportedOperationException("Payload %s may not be sent …")}，
 * 通道存在性来自 {@code hasChannel(ICommonPacketListener, Identifier)}，
 * 而 {@code register(...)} 的 {@code @param optional} 写明
 * 「Any connection with missing non-optional payloads is denied」）。
 * 本线因此规定：<b>任何自定义包的服务端发送都不得绕过 {@link #sendTo}</b>。</p>
 *
 * <p><b>协议版本守卫的三层口径（本轮零升号，D3：网络协议标尺取 {@code "1"}）</b>：
 * <ol>
 *   <li>NeoForge 加载器级：{@code onRegisterPayloadHandlers} 里的
 *       {@code event.registrar(LrNetworkProtocol.PLAY_PROTOCOL)}（平台席正在改这段，只给符号不给行号），
 *       握手里版本串不一致会让整组通道协商失败、连接被拒；<b>该 registrar 目前没带
 *       {@code optional()}，与源线不等价，是阻断项（台账 NET-1）</b>。</li>
 *   <li>Fabric 自建：加载器<b>没有</b>内建通道版本协商（已核：{@code PayloadTypeRegistry} 与
 *       {@code registerGlobalReceiver} 都不接受版本参数），等价物是
 *       {@code fabric-mod-protocol-api-v1} 的 {@code ModProtocolRegistry.register(...)} 严格相等谓词，
 *       由平台层在构造期经 {@code registerProtocolGuard()} 登记，
 *       三段 requirement 都取 {@link LrNetworkProtocol#PLAY_PROTOCOL}。</li>
 *   <li>本类的应用级：发送前 {@link #canSend} 通道存在性守卫 + 丢弃计数与每通道一次告警。
 *       它只回答「对面认识这个通道 id 吗」，<b>不等于</b>版本匹配（本类第 3 段的三层口径；实测项 LR263-LIVE-N-03），
 *       字段布局变更必须靠上面两层拦住。</li>
 * </ol></p>
 *
 * <p>红线相关：本类不访问区块、不读天气状态，只做注册/派发/计数；
 * 三条版本标尺的任何一处都不在这里定义（唯一来源是 {@link LrNetworkProtocol}）。</p>
 */
public final class LrNetwork {

    /** 已安装的领域侧发送出口；后续 {@code StormManager} 片按 {@link #stormSink()} 取用。 */
    private static final StormSyncSink STORM_SINK = new StormSyncBroadcaster();

    private static final Map<Identifier, LongAdder> SENT = new ConcurrentHashMap<>();
    private static final Map<Identifier, LongAdder> SKIPPED = new ConcurrentHashMap<>();
    /** 已提示过「通道不被对端认识」的通道，每通道一次；{@link #resetWarnings()} 复位。 */
    private static final Set<Identifier> WARNED_SKIP = ConcurrentHashMap.newKeySet();

    /** 本线全部 7 个通道 id，顺序与 {@link #register()} 一致（诊断与门禁共用）。 */
    public static final Identifier[] ALL_CHANNELS = {
            WeatherStatePayload.TYPE.id(),
            StormSyncPayload.TYPE.id(),
            WeatherMapPayload.TYPE.id(),
            WeatherMapDeltaPayload.TYPE.id(),
            WeatherFieldPayload.TYPE.id(),
            WeatherMapRequestPayload.TYPE.id(),
            WeatherMapRefreshPayload.TYPE.id(),
    };

    private static volatile boolean registered;

    private LrNetwork() {
    }

    // ---------------------------------------------------------------------------------------------
    // 注册
    // ---------------------------------------------------------------------------------------------

    /**
     * 注册全部 7 个通道并接好发送守卫与告警复位点。两侧模组入口各调用一次。
     *
     * @return {@code true} 表示本次调用完成了注册；{@code false} 表示重复调用（已打 error）
     */
    public static synchronized boolean register() {
        if (registered) {
            Constants.LOG.error("LrNetwork.register() 被重复调用；通道只在 mod 构造期注册一次，忽略本次");
            return false;
        }
        registered = true;

        // ---- 服务端 → 客户端（5 个） ----
        Services.PLATFORM.registerPlayPayload(WeatherStatePayload.TYPE, WeatherStatePayload.STREAM_CODEC,
                PayloadDirection.S2C, LrNetwork::handleWeatherState);
        Services.PLATFORM.registerPlayPayload(StormSyncPayload.TYPE, StormSyncPayload.STREAM_CODEC,
                PayloadDirection.S2C, LrNetwork::handleStormSync);
        Services.PLATFORM.registerPlayPayload(WeatherMapPayload.TYPE, WeatherMapPayload.STREAM_CODEC,
                PayloadDirection.S2C, LrNetwork::handleWeatherMap);
        Services.PLATFORM.registerPlayPayload(WeatherMapDeltaPayload.TYPE, WeatherMapDeltaPayload.STREAM_CODEC,
                PayloadDirection.S2C, LrNetwork::handleWeatherMapDelta);
        Services.PLATFORM.registerPlayPayload(WeatherFieldPayload.TYPE, WeatherFieldPayload.STREAM_CODEC,
                PayloadDirection.S2C, LrNetwork::handleWeatherField);

        // ---- 客户端 → 服务端（2 个） ----
        Services.PLATFORM.registerPlayPayload(WeatherMapRequestPayload.TYPE, WeatherMapRequestPayload.STREAM_CODEC,
                PayloadDirection.C2S, LrNetwork::handleMapRequest);
        Services.PLATFORM.registerPlayPayload(WeatherMapRefreshPayload.TYPE, WeatherMapRefreshPayload.STREAM_CODEC,
                PayloadDirection.C2S, LrNetwork::handleMapRefresh);

        // 截断/丢弃告警的复位点，与源线三处对齐：停服（源线 ServerStoppedEvent 监听器）、
        // 全局数据包重同步（源线 OnDatapackSyncEvent 监听器的 player == null 分支）、
        // 配置重载（源线 invalidateWeatherCaches()，由 ModConfigEvent.Loading/Reloading 触发）。
        Services.PLATFORM.onServerStopped(server -> resetWarnings());
        Services.PLATFORM.onConfigReload(LrNetwork::resetWarnings);
        Services.PLATFORM.onDatapackSync((server, player) -> {
            if (player == null) {
                // player != null 是单玩家进服同步，不是 /reload；源线同样只在全局分支复位
                // （SRC/Localizedrain.java 的 OnDatapackSyncEvent 监听器入口那个
                //  {@code if (event.getPlayer() == null)} 判据）。
                resetWarnings();
            }
        });

        Constants.LOG.info("已注册 7 个 play payload（S2C=5，C2S=2）：{}；风暴同步出口 = {}",
                LrNetworkProtocol.describe(Services.PLATFORM.getPlatformName()),
                STORM_SINK.getClass().getName());
        if (!NetworkSinks.hasClientInbound() || !NetworkSinks.hasServerQuery()) {
            Constants.LOG.info("提示：网络消费者尚未安装（客户端入站={}，服务端请求={}）。"
                            + "在对应切片安装前，已解码的包会计入丢弃计数并每通道告警一次",
                    NetworkSinks.hasClientInbound(), NetworkSinks.hasServerQuery());
        }
        return true;
    }

    /** 已完成注册（诊断用；未注册时所有发送都会被守卫拦下）。 */
    public static boolean isRegistered() {
        return registered;
    }

    /**
     * 领域层→网络层的风暴发送出口。 {@code StormManager}（后续片）应依赖 {@link StormSyncSink} 接口而不是本方法，
     * 以免 import payload 类型；本方法只是让那一块切片「拿得到实现」的安装位置
     * （源线对应 {@code SRC/Localizedrain.java} 的 mod 构造期里那句
     * {@code StormManager.setSyncSink(new StormSyncBroadcaster())}，
     * 本线还没有 {@code StormManager}，故由网络层持有单例、切片到位后由它接走）。
     */
    public static StormSyncSink stormSink() {
        return STORM_SINK;
    }

    /** 复位所有「只警告一次」标记（截断告警 + 无通道跳过 + 无消费者丢弃）。 */
    public static void resetWarnings() {
        StormSyncBroadcaster.resetWarnings();
        NetworkSinks.resetWarnings();
        WARNED_SKIP.clear();
    }

    // ---------------------------------------------------------------------------------------------
    // 发送（全部带通道守卫）
    // ---------------------------------------------------------------------------------------------

    /**
     * 只在对方确实注册了该通道时才发送。对应源线 {@code LocalizedrainNetwork#canSend}
     * （{@code player != null && player.connection != null && hasChannel(...)}；
     * 本线的 {@code connection} 判空由平台层实现承担，见两侧 {@code hasSendChannel}）。
     *
     * <p>调用方在「整段计算都很贵」时可以先行 {@code canSend} 判一次跳过构造（源线
     * {@code SRC/weather/WeatherFieldService.java} 的 {@code tick(ServerLevel)} 里，向每个玩家发风场包前
     * 先 {@code canSend} 判一次再构造 payload，就是这个用法），否则直接 {@link #sendTo} 即可。</p>
     */
    public static boolean canSend(ServerPlayer player, CustomPacketPayload.Type<?> type) {
        return player != null && type != null && Services.PLATFORM.hasSendChannel(player, type.id());
    }

    /**
     * 守卫式单发：不认识通道就不发，并给出可定位的一次性告警。
     *
     * <p>源线这里刻意静默（{@code SRC/network/LocalizedrainNetwork.java} 的
     * {@code sendTo(ServerPlayer, CustomPacketPayload)} 方法头注释「登录/换维度时已提示过协议不一致」），
     * 但本线还没有那套登录期提示，静默会让「联机没数据」这类问题无从下手，因此改为每通道告警一次。
     * 差异已进台账（NET-3），行为差异仅限日志，不影响发送判定。</p>
     *
     * @return 真正交出发送才为 {@code true}
     */
    public static boolean sendTo(ServerPlayer player, CustomPacketPayload payload) {
        if (player == null || payload == null) {
            return false;
        }
        Identifier channel = payload.type().id();
        if (!Services.PLATFORM.sendToPlayer(player, payload)) {
            count(SKIPPED, channel);
            if (WARNED_SKIP.add(channel)) {
                Constants.LOG.warn("向玩家 {} 发送 {} 被通道守卫拦下（对端未注册该通道，可能是原版客户端）；"
                                + "本通道后续同类跳过不再重复提示", player.getScoreboardName(), channel);
            }
            return false;
        }
        count(SENT, channel);
        return true;
    }

    /**
     * 客户端 → 服务端发送，对应源线在 {@code SRC/client/ClientWeatherHooks.java} 的
     * {@code onChunkLoad(ChunkEvent.Load)} 与 {@code SRC/client/ClientWeatherMap.java} 的
     * {@code requestRefresh()} 里「先 {@code NetworkRegistry.hasChannel(connection, id)}
     * 再 {@code PacketDistributor.sendToServer}」的写法。
     *
     * <p><b>本线的等价写法与残余缺口</b>：平台层没有客户端侧的通道查询（
     * {@code IPlatformHelper#hasSendChannel} 只接受 {@link ServerPlayer}，两侧实现同），
     * 因此改为拦住 NeoForge 在 {@code NetworkRegistry.checkPacket} 抛出的
     * {@link UnsupportedOperationException}（取证：加载器 sources jar 里
     * {@code NetworkRegistry.checkPacket(Packet, ClientCommonPacketListener)} 在 {@code hasChannel} 判假后
     * 抛出的正是 {@code "Payload %s may not be sent to the server!"}），
     * 转成一次性告警而不是让客户端被异常踢出。只拦这一种异常：别的运行时错误照旧上抛，
     * 不做「吞掉一切」的假稳健。专用服务端上 {@code sendToServer} 是语义性 no-op（返回 false），
     * 不是占位实现。Fabric 侧若服务端无本模组，断线由服务端发起，客户端拦不到——该残余风险
     * 已进差异台账（NET-4）并列在待实机项。</p>
     */
    public static boolean sendToServer(CustomPacketPayload payload) {
        if (payload == null) {
            return false;
        }
        Identifier channel = payload.type().id();
        try {
            if (!Services.PLATFORM.sendToServer(payload)) {
                count(SKIPPED, channel);
                return false;
            }
        } catch (UnsupportedOperationException failure) {
            count(SKIPPED, channel);
            if (WARNED_SKIP.add(channel)) {
                Constants.LOG.warn("客户端发送 {} 被服务端通道拒绝（服务器没有本模组？）；已拦下以避免断线，"
                        + "本通道后续同类跳过不再重复提示", channel);
            }
            Constants.LOG.debug("sendToServer({}) 抛出 UnsupportedOperation 的堆栈", channel, failure);
            return false;
        }
        count(SENT, channel);
        return true;
    }

    // ---------------------------------------------------------------------------------------------
    // 诊断
    // ---------------------------------------------------------------------------------------------

    /** 某通道成功交出的发送数。 */
    public static long sentCount(Identifier channel) {
        return sum(SENT, channel);
    }

    /** 某通道被守卫拦下的发送数（无通道 / 非客户端 / 无连接）。 */
    public static long skippedCount(Identifier channel) {
        return sum(SKIPPED, channel);
    }

    /** 一行一通道的注册与流量摘要，供后续 {@code /lr} 诊断子命令直接打印。 */
    public static Map<String, String> describeChannels() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Identifier channel : ALL_CHANNELS) {
            out.put(channel.toString(), "sent=" + sum(SENT, channel)
                    + " skipped=" + sum(SKIPPED, channel)
                    + " unrouted=" + NetworkSinks.droppedCount(channel));
        }
        return out;
    }

    private static void count(Map<Identifier, LongAdder> map, Identifier channel) {
        map.computeIfAbsent(channel, key -> new LongAdder()).increment();
    }

    private static long sum(Map<Identifier, LongAdder> map, Identifier channel) {
        LongAdder adder = map.get(channel);
        return adder == null ? 0L : adder.sum();
    }

    // ---------------------------------------------------------------------------------------------
    // 接收处理器（每个都先切主线程，再写状态或派发）
    //
    // 派发时机（台账 NET-7，写给后续切片）：两侧平台层的 PlayPayloadContext#executeOnMainThread
    // 都是**排队**执行——NeoForge 是 IPayloadContext#enqueueWork，Fabric 是 server()/client().execute。
    // 源线的接收处理器是在网络回调栈里同帧直写客户端持有类，所以本线各消费者看到的到端状态
    // 比源线晚一个 tick（例如变天包到端后，Xaero 桥接与小地图同帧读到的是上一 tick 值一次）。
    // 后续片若依赖「包到即生效」，要么接受这一 tick 的延迟，要么回平台席改派发策略，
    // 不要在本类里改成直接 run()——那会把线程保证一起拆掉。
    // ---------------------------------------------------------------------------------------------

    /**
     * {@code weather_state}：先写 {@link ClientWeatherTargets}（源线 {@code SRC/network/LocalizedrainNetwork.java}
     * 的 {@code register(RegisterPayloadHandlersEvent)} 里 {@code WeatherStatePayload} 处理器 lambda
     * 的第一条语句就是 {@code ClientWeatherTargets.set(...)}），再把图层/视觉刷新交给已安装的客户端消费者；
     * 未安装则计入丢弃并告警。
     * 源线该 lambda 末尾那句 {@code ClientWeatherVisuals.refresh(Minecraft.getInstance())}
     * 属客户端视觉切片，网络层不调用 {@code net.minecraft.client.*}（守卫 STR-01② 的白名单是有意冻结的）。
     */
    private static void handleWeatherState(WeatherStatePayload payload, PlayPayloadContext context) {
        context.executeOnMainThread(() -> {
            ClientWeatherTargets.set(payload.raining(), payload.thundering(),
                    payload.typeKey(), payload.typeId(), payload.intensity());
            NetworkSinks.deliverWeatherState(payload);
        });
    }

    /** {@code storm_sync}：模式变化时要顺带清旧图层，该判断需要旧值，整包交给消费者
     *  （源线 {@code SRC/network/LocalizedrainNetwork.java} 的 {@code register(...)} 里
     *  {@code StormSyncPayload} 处理器 lambda 就是整包交给 {@code ClientStormCache}）。 */
    private static void handleStormSync(StormSyncPayload payload, PlayPayloadContext context) {
        context.executeOnMainThread(() -> NetworkSinks.deliverStormSync(payload));
    }

    /** {@code weather_map}：云图全量快照（源线 {@code SRC/network/LocalizedrainNetwork.java} 的
     *  {@code register(...)} 里 {@code WeatherMapPayload} 处理器）。 */
    private static void handleWeatherMap(WeatherMapPayload payload, PlayPayloadContext context) {
        context.executeOnMainThread(() -> NetworkSinks.deliverWeatherMap(payload));
    }

    /** {@code weather_map_delta}：云图增量（源线 {@code SRC/network/LocalizedrainNetwork.java} 的
     *  {@code register(...)} 里 {@code WeatherMapDeltaPayload} 处理器）。 */
    private static void handleWeatherMapDelta(WeatherMapDeltaPayload payload, PlayPayloadContext context) {
        context.executeOnMainThread(() -> NetworkSinks.deliverWeatherMapDelta(payload));
    }

    /** {@code weather_field}：片模式天气场（源线 {@code :97-98}）。 */
    private static void handleWeatherField(WeatherFieldPayload payload, PlayPayloadContext context) {
        context.executeOnMainThread(() -> NetworkSinks.deliverWeatherField(payload));
    }

    /**
     * {@code weather_map_request}（C2S）：源线 {@code :100-105} 直接把 {@code context.player()} 强转
     * {@link ServerPlayer}。本线改成 {@code instanceof} 收窄：转失败时告警而不是抛
     * {@code ClassCastException}——C2S 通道理论上只会由服务端主线程收到 {@link ServerPlayer}，
     * 真出现异常说明加载器回调时机变了，宁可留一条可定位日志。
     */
    private static void handleMapRequest(WeatherMapRequestPayload payload, PlayPayloadContext context) {
        context.executeOnMainThread(() -> {
            if (context.player() instanceof ServerPlayer player) {
                NetworkSinks.deliverMapRequest(player);
            } else {
                Constants.LOG.warn("收到 {} 但回调上下文没有 ServerPlayer（实际 {}），已忽略",
                        WeatherMapRequestPayload.TYPE.id(),
                        context.player() == null ? "null 玩家" : context.player().getClass().getName());
            }
        });
    }

    /** {@code weather_map_refresh}（C2S）：按需增量刷新（源线 {@code :107-112}）。 */
    private static void handleMapRefresh(WeatherMapRefreshPayload payload, PlayPayloadContext context) {
        context.executeOnMainThread(() -> {
            if (context.player() instanceof ServerPlayer player) {
                NetworkSinks.deliverMapRefresh(player);
            } else {
                Constants.LOG.warn("收到 {} 但回调上下文没有 ServerPlayer（实际 {}），已忽略",
                        WeatherMapRefreshPayload.TYPE.id(),
                        context.player() == null ? "null 玩家" : context.player().getClass().getName());
            }
        });
    }
}
