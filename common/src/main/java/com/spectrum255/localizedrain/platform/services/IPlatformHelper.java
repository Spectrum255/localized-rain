package com.spectrum255.localizedrain.platform.services;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.serialization.Codec;
import com.spectrum255.localizedrain.platform.config.ConfigPaths;
import com.spectrum255.localizedrain.platform.render.DeviceClass;
import com.spectrum255.localizedrain.platform.render.GraphicsApi;
import com.spectrum255.localizedrain.platform.render.RenderBackendInfo;
import com.spectrum255.localizedrain.platform.render.RenderBackendProbe;
import com.spectrum255.localizedrain.platform.render.RenderBackendReader;
import java.nio.file.Path;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * 加载器无关的平台出口。26.3 双加载器线上，凡是「同一个语义、两套 API」的东西都必须从这里出去，
 * {@code common} 领域代码不得直接导入 {@code net.fabricmc.*} 或 {@code net.neoforged.*}。
 *
 * <p>参数与返回类型只允许两类：原版类型（两侧名字一致，见下方取证）与 JDK 类型。
 * {@code net.minecraft.resources.Identifier} 而不是 {@code ResourceLocation}——26.3 已整体改名
 * （复核方式：对 common 编译视图的原版类面搜 {@code ResourceLocation}，命中 0；改名后的类声明行是
 * {@code [mc] net/minecraft/resources/Identifier.java} 的类声明行
 * {@code public final class Identifier implements Comparable<Identifier>}，视图 [mc] 与 [vp] 一致）。
 * NeoForge 与 Fabric 两侧的字节码同样只有 {@code Identifier}）。
 *
 * <p><b>调用时机契约</b>（两套实现都按它写，违反会静默丢注册）：
 * <ul>
 *   <li>{@code register*} 系列必须在 mod 构造／mod 初始化阶段调用，不得延迟到服务端启动之后。</li>
 *   <li>{@code on*} 系列事件订阅可以在任何时刻调用；若在窗口已开之后调用，实现必须立刻补发
 *       （见两侧实现里的 {@code fired} 标志），不能静默丢弃订阅者。</li>
 *   <li>查询类（{@code is*}、{@code get*}）任意线程任意时刻安全。</li>
 * </ul>
 */
public interface IPlatformHelper {

    // ---------------------------------------------------------------------------------------------
    // 身份与环境
    // ---------------------------------------------------------------------------------------------

    /** @return 加载器名（{@code "Fabric"} / {@code "NeoForge"}），用于日志与诊断输出。 */
    String getPlatformName();

    /**
     * @param modId 要查询的 mod id
     * @return 该 mod 是否装载。源线用它做兼容门控（如 {@code ModList.get().isLoaded("weatherplus")}），
     *         移植后一律走这里。
     */
    boolean isModLoaded(String modId);

    /** @return 是否开发环境（NeoForge {@code !FMLLoader.getCurrent().isProduction()}，Fabric 同名方法）。 */
    boolean isDevelopmentEnvironment();

    /** @return {@code "development"} 或 {@code "production"}。 */
    default String getEnvironmentName() {
        return isDevelopmentEnvironment() ? "development" : "production";
    }

    /**
     * 是否物理客户端。取证：Fabric {@code FabricLoader#getEnvironmentType() == EnvType.CLIENT}
     * （loader 0.20.1，{@code javap} 确认 {@code getEnvironmentType}/{@code getConfigDir} 均为
     * {@code public abstract}）；NeoForge {@code FMLEnvironment.getDist().isClient()}——注意 26.3 的
     * {@code FMLEnvironment} <b>不再有 {@code dist} 字段</b>，只有 {@code getDist()}
     * （{@code javap} 于 {@code loader-12.0.17.jar}），{@code Dist} 由
     * {@code net.neoforged:mergetool}（neoforge pom 的编译依赖）里的
     * {@code net.neoforged.api.distmarker.Dist} 提供，含 {@code isClient()}/{@code isDedicatedServer()}。
     *
     * <p>渲染后端判定、客户端 payload 注册、专用服务端守卫都依赖它，且必须是这个方法：
     * 用 {@code Class.forName("net.minecraft.client.Minecraft")} 之类推断在 NeoForge 上不可靠
     * （它两侧共用一个 MC jar）。
     */
    boolean isClient();

    /** @return 是否专用服务端。与 {@link #isClient()} 互斥但不等价（集成客户端两者皆 false）。 */
    boolean isDedicatedServer();

    /**
     * 取某个已装载 mod 的版本串，用于「版本必须精确匹配才启用联动」这类门控
     * （源线 {@code SRC/client/volume/VolumeBackendFactory.java} 的 {@code create()} 里，对
     * {@code vulkanmod} 取 {@code ModList.get().getModContainerById(...)} 再读
     * {@code getModInfo().getVersion()} 做精确版本比较，就是这个模式）。
     *
     * <p>取证：NeoForge {@code ModList.get().getModContainerById(id).map(c -> c.getModInfo().getVersion())}
     * （{@code IModInfo#getVersion()} 返回 {@code org.apache.maven.artifact.versioning.ArtifactVersion}）；
     * Fabric {@code FabricLoader.getInstance().getModContainer(id).map(m -> m.getMetadata().getVersion()
     * .getFriendlyString())}。
     *
     * @param modId 目标 mod id
     * @return 版本串；未装载或取不到时为 {@link Optional#empty()}
     */
    Optional<String> getModVersion(String modId);

    // ---------------------------------------------------------------------------------------------
    // 渲染后端能力判定（D13 / D14 的服务端化前置；读取体在 loader 客户端，common 只做调度）
    // ---------------------------------------------------------------------------------------------

    /**
     * 当前生效的渲染后端与用户偏好。专用服务端、渲染器未初始化、或底层类缺失时返回
     * {@link RenderBackendInfo#isKnown()} 为 false 的快照并带 {@code note}，绝不假装成 OpenGL。
     *
     * <p><b>G2-P3 的结构性变更</b>：读取体已从 common 迁到两侧 loader 模块的客户端嵌套类
     * （{@code *PlatformHelper.ClientRenderBackendReader}），并在构造期按 {@link #isClient()} 注册进
     * {@link RenderBackendProbe}。原因是 26.3 的专用服务端 jar 里 {@code net/minecraft/client/}、
     * {@code com/mojang/blaze3d/}、{@code com/mojang/renderpearl/} 三个包命中数全为 0（复核方式与
     * 实际读数就近写在 {@link RenderBackendReader} 的类注释里），common 主源码只要静态
     * 引用其中任何一个，服务端就带着 {@code NoClassDefFoundError} 风险。中立模型
     * （{@link RenderBackendInfo}／{@link GraphicsApi}／{@link DeviceClass}）与
     * {@code VolumeBackend} 工厂所需的扩展接缝都保留在 common。
     *
     * <p>为什么这仍是平台层出口而不是让领域代码直接读 {@code RenderSystem}：
     * <ul>
     *   <li>{@code RenderSystem.getBackendDescription()} <b>判不出后端</b>——字节码实现是
     *       {@code "LWJGL version %s"}，只有 LWJGL 版本。台账里把它列为候选，本轮已证伪。</li>
     *   <li>{@code RenderSystem.getDevice()} 未初始化时抛 {@code IllegalStateException}，
     *       只有 {@code tryGetDevice()} 会返回 null。</li>
     *   <li>专用服务端上整套渲染实现类不可达，所以「先判侧、再探测」的顺序必须由加载器提供侧信息，
     *       且「探测」这一步必须由加载器在客户端提供实现。</li>
     * </ul>
     * 具体读取约束与取证见 {@link RenderBackendProbe} 与 {@link RenderBackendReader}。
     *
     * @return 后端快照，永不为 null；建议在客户端初始化早期取一次并缓存（会话内不会切换）
     */
    default RenderBackendInfo getRenderBackend() {
        return RenderBackendProbe.probe(isClient());
    }

    // ---------------------------------------------------------------------------------------------
    // 配置目录与重载信号
    // ---------------------------------------------------------------------------------------------

    /**
     * 游戏全局 config 目录（不含本模组子目录）。NeoForge {@code FMLPaths.CONFIGDIR.get()}——注意
     * {@code FMLPaths} 只有 {@code get()}，没有 {@code getPath()}；Fabric {@code FabricLoader.getConfigDir()}
     * （同名旧方法 {@code getConfigDirectory()} 返回 {@code File} 且已 {@code @Deprecated}，不用）。
     *
     * @return 配置根目录，永不为 null
     */
    Path getConfigDirectory();

    /**
     * 本模组的配置目录 {@code <config>/localizedrain}。目录名统一由 {@link ConfigPaths} 给出，
     * 与源线的用户可见路径一致。
     *
     * @return 模组配置目录
     */
    default Path getModConfigDirectory() {
        return ConfigPaths.modConfigDirectory(getConfigDirectory());
    }

    /**
     * 当前存档的每存档配置目录 {@code <world>/serverconfig}。
     *
     * <p>这个方法默认实现就够了，因为路径来自<b>原版</b> API：
     * {@code MinecraftServer#getWorldPath(LevelResource)}（取证视图 [mc]：该方法是
     * {@code return this.storageSource.getLevelPath(resource);} 的单行转发），
     * {@code LevelResource} 在 26.3 是 {@code record LevelResource(String id)}
     * （取证视图 [mc] 里该文件的顶层 record 声明行），所以
     * {@code new LevelResource("serverconfig")} 可用作自定义目录（1.21.1 时代它是枚举）。
     *
     * <p><b>需要裁定的差异（P1-A1）</b>：NeoForge 26.3 的原生每存档配置目录改名为
     * {@code syncedconfig}——{@code ServerLifecycleHooks#getSyncedConfigPath(MinecraftServer)} 用的就是
     * {@code server.getWorldPath(new LevelResource("syncedconfig"))}，且 {@code ModConfig.Type} 在 26.3 是
     * {@code LOCAL/CLIENT/SYNCED/STARTUP}（<b>{@code COMMON}/{@code SERVER} 已不存在</b>）。本线若沿用
     * {@code serverconfig} 就两侧路径一致、但放弃 NeoForge 原生配置层；若改用 {@code syncedconfig} 就
     * NeoForge 侧拿到原生 SYNCED 语义、Fabric 侧要接受一个「加载器习惯之外」的目录名。这里先取
     * 「与源线用户可见路径一致」的 {@code serverconfig}，改口径请连同 {@link ConfigPaths} 一起定。
     *
     * @param server 当前服务端实例
     * @return 该存档的 {@code serverconfig} 目录（可能尚未存在，调用方负责创建）
     */
    default Path getWorldConfigDirectory(MinecraftServer server) {
        return ConfigPaths.worldConfigDirectory(server);
    }

    /**
     * 订阅「配置可能变了」的信号。
     *
     * <p><b>本方法的触发点集合与热重载语义尚未定案</b>：路由 B（保持现状的「NeoForge 触发点子集」）
     * 与路由 C（在 Fabric 侧补一个真实的配置事件）的代价对照、以及「同一次改动会不会把失效动作错发多次」
     * 的具体路径<b>都还没有定案</b>，结论由项目经理裁定；本接口不预设立场，也不把任何一条路由写成承诺。
     * 在下面这段话被替换之前，都不要把它当成「已定的对外承诺」来引用。
     *
     * <p>NeoForge：MOD 总线上的 {@code ModConfigEvent.Loading} 与 {@code ModConfigEvent.Reloading}
     * （{@code net.neoforged.fml.event.config.ModConfigEvent}，实现 {@code IModBusEvent}），与源线
     * {@code SRC/Localizedrain.java} mod 构造期里那两条把 {@code ModConfigEvent.Loading} 与
     * {@code ModConfigEvent.Reloading} 都指向 {@code invalidateWeatherCaches()} 的接法一致。
     *
     * <p>Fabric：<b>加载器没有配置生命周期概念</b>（{@code fabric-config-*} 在 0.170 不存在，已核实），
     * 因此这里在「服务端启动期间」与「数据包重载完成」两个时刻补发。实测落点是
     * 等价入口是 {@code FabricPlatformHelper#registerLifecycleBridges()}（本仓 fabric 模块）里的
     * {@code ServerLifecycleEvents.SERVER_STARTING.register(...)} 段，与
     * {@code ServerLifecycleEvents.END_DATA_PACK_RELOAD.register(...)} 段里
     * {@code !event.failed()} 的成功分支（失败分支只打一条 WARN 后 {@code return}，不分发本监听器）——
     * 注意是 {@code SERVER_STARTING} 而<b>不是</b> {@code SERVER_STARTED}，措辞与代码必须按这个读。
     * NeoForge 侧对应四处：{@code NeoForgePlatformHelper#subscribeModBus()} 里
     * {@code ModConfigEvent.Loading} 与 {@code ModConfigEvent.Reloading} 两个监听器，以及
     * {@code NeoForgePlatformHelper#subscribeGameBus()} 里的 {@code ServerStartedEvent} 监听器
     * （server-started，与 {@code ServerStartedEvent} 同批）和 {@code OnDatapackSyncEvent} 监听器
     * （datapack-reload，仅 {@code getPlayer() == null} 的全局重载）。
     *
     * <p><b>「子集」这句话的成立条件（旧口径未写，容易被误读成结构性事实）</b>：本线目前<b>没有注册任何
     * {@code ModConfig}</b>（可复核：三端 {@code src/main} 里除 {@code NeoForgePlatformHelper#subscribeModBus()}
     * 里的 {@code ModConfigEvent.Loading}／{@code ModConfigEvent.Reloading} 两个监听器之外，
     * 没有任何 {@code ModConfig} 构造或注册调用），所以
     * {@code subscribeModBus()} 那两处今天一次都不触发，两侧实际都是「启动一次 + 重载一次」；差异只剩时点
     * （{@code SERVER_STARTING} vs {@code ServerStartedEvent}）与线程（NeoForge 的文件监听可能把
     * {@code ModConfigEvent} 投递到<b>非主线程</b>，Fabric 两处都在服务端线程）。等配置层落地、
     * 注册了 N 个 {@code ModConfig} 之后，NeoForge 的触发次数才会按<b>每个配置文件</b>放大，
     * 「子集」才成立。
     *
     * <p>文件被手改后的热重载在两侧都靠调用方自己的轮询（源线已有先例：
     * {@code SRC/ConfigFiles.java} 的 {@code pollWeatherMode(ServerLevel)} 比较文件 mtime 后
     * 重新解析原始 TOML 取 {@code general.weatherMode}）——
     * 但<b>本线目前没有任何轮询器实现</b>，这句话描述的是「谁该负责」，不是「已经存在」。
     *
     * @param listener 配置变化后要执行的失效动作（如源线的 {@code invalidateWeatherCaches()}）；
     * 理由见上面 {@code subscribeModBus()} 里那两处监听器
     *                 的按文件放大，与上面「NeoForge 侧对应四处」逐条列出的触发点清单
     */
    void onConfigReload(Runnable listener);

    // ---------------------------------------------------------------------------------------------
    // 数据包注册表
    // ---------------------------------------------------------------------------------------------

    /**
     * 声明一个数据包注册表。<b>必须在 mod 构造／初始化阶段调用</b>。
     *
     * <p>取证：NeoForge 26.3 的入口是 {@code NewDatapackRegistryEvent}
     * （1.21.1 的 {@code DataPackRegistryEvent.NewRegistry} 已改名）上的
     * {@code worldRegistry(ResourceKey, Codec, Codec)} / {@code reloadableRegistry(ResourceKey, Codec)}；
     * Fabric 是 {@code DynamicRegistries.register}/{@code registerSynced}/{@code registerReloadable}。
     *
     * <p><b>已知能力缺口（P1-A3，不是实现偷懒）</b>：NeoForge 的 {@code reloadableRegistry} 在本机
     * 证据里没有带 network codec 的重载，Fabric 的 {@code registerReloadable} 同样只有
     * {@code (ResourceKey, Codec)}。也就是说「可重载层 + 自定义同步编解码器」这一组合两侧都不保证可得；
     * 需要联机同步的注册表请按 {@link DatapackRegistryLayer#WORLD} 设计。选层是产品行为，见该枚举说明。
     *
     * @param registryKey   注册表 key，{@code ResourceKey.createRegistryKey(Identifier...)} 构造
     * @param elementCodec  元素编解码器（磁盘）
     * @param networkCodec  同步编解码器；传 null 表示不同步
     * @param layer         所属层
     * @param <T>           注册表元素类型
     */
    <T> void registerDatapackRegistry(ResourceKey<? extends Registry<T>> registryKey,
                                      Codec<T> elementCodec,
                                      Codec<T> networkCodec,
                                      DatapackRegistryLayer layer);

    // ---------------------------------------------------------------------------------------------
    // 播放阶段 payload
    // ---------------------------------------------------------------------------------------------

    /**
     * 注册一个播放阶段的自定义 payload 及其接收端。<b>必须在 mod 构造／初始化阶段调用</b>。
     *
     * <p>取证：NeoForge {@code RegisterPayloadHandlersEvent#registrar(String version)} 返回
     * {@code PayloadRegistrar}，链式 {@code playToClient/playToServer(Type, StreamCodec, IPayloadHandler)}；
     * 注意它<b>没有</b> {@code version(String)}，只有 {@code versioned(String)} 与 {@code optional()}。
     * Fabric 是 {@code PayloadTypeRegistry.clientboundPlay()/serverboundPlay().register(Type, StreamCodec)}
     * 加 {@code ServerPlayNetworking.registerGlobalReceiver}/{@code ClientPlayNetworking.registerGlobalReceiver}。
     *
     * <p><b>网络协议标尺</b>：NeoForge 侧的 registrar 版本串取
     * {@link com.spectrum255.localizedrain.platform.network.LrNetworkProtocol#PLAY_PROTOCOL}
     * （D3：本线从 {@code "1"} 起算，不承接 1.21.1 的 {@code "14"}）。Fabric 没有等价的加载器内建版本
     * 协商（已核实：公开 API 里无通道版本，旧握手在 {@code net.fabricmc.fabric.impl.networking.*} 内部），
     * 因此 Fabric 侧的守卫必须自建，方案与缺口见 {@code LrNetworkProtocol} 的类注释与该类型的实现位置。
     *
     * @param type      payload 类型（{@code new CustomPacketPayload.Type<>(Identifier...)})
     * @param codec     流编解码器，与原版 {@code RegistryFriendlyByteBuf} 兼容
     * @param direction 方向，决定谁注册接收端
     * @param handler   接收回调，运行在 {@link PlayPayloadContext#executeOnMainThread(Runnable)} 之内
     * @param <T>       payload 类型参数
     */
    <T extends CustomPacketPayload> void registerPlayPayload(CustomPacketPayload.Type<T> type,
                                                             StreamCodec<? super RegistryFriendlyByteBuf, T> codec,
                                                             PayloadDirection direction,
                                                             PayloadHandler<T> handler);

    /** payload 接收回调。{@code common} 侧实现，平台层负责在正确线程与正确侧调用它。 */
    @FunctionalInterface
    interface PayloadHandler<T extends CustomPacketPayload> {
        void handle(T payload, PlayPayloadContext context);
    }

    /**
     * 该连接是否能收这个通道（发送前置守卫）。
     *
     * <p>源线用它避免向原版客户端发未注册 payload 直接崩服
     * （{@code SRC/network/LocalizedrainNetwork.java} 的 {@code canSend(ServerPlayer, Type)} 里那句
     * {@code NetworkRegistry.hasChannel(player.connection, type.id())}，配套 {@code sendTo} 只在
     * {@code canSend} 为真时才发）。
     *
     * <p>取证：NeoForge 26.3 为
     * {@code net.neoforged.neoforge.network.registration.NetworkRegistry#hasChannel(Connection,
     * ConnectionProtocol, Identifier)}（或由 {@code ICommonPacketListener} 扩展
     * {@code hasChannel(Identifier)} 代跑），Fabric 为
     * {@code ServerPlayNetworking.canSend(ServerPlayer, Identifier)}（只有 {@code ServerPlayer} 重载，
     * 没有 {@code Player} 重载，已核实）。
     *
     * <p><b>语义边界（P1-A4）</b>：本方法只回答「对面认识这个通道 id 吗」。NeoForge 额外保证通道版本串
     * 已在握手里对齐（版本不符会整条协商失败、连接被拒）；Fabric 没有这层，所以对 Fabric 侧而言本方法
     * <b>不等于</b>「协议版本匹配」，字段布局变更必须靠 {@code LrNetworkProtocol} 的自建守卫或行为层兼容
     * 兜住。调用方不得把本方法当版本校验用。
     *
     * @param player    目标玩家
     * @param channelId 通道 id（payload 的 {@code type().id()}，不是 payload 本身）
     * @return 可以发送才为 true
     */
    boolean hasSendChannel(ServerPlayer player, Identifier channelId);

    /**
     * 向某个玩家发送 payload，带通道守卫（不认识就不发）。
     *
     * <p>取证：NeoForge {@code PacketDistributor#sendToPlayer(ServerPlayer, CustomPacketPayload, ...)}；
     * Fabric {@code ServerPlayNetworking#send(ServerPlayer, CustomPacketPayload)}。两侧都要求注册过类型。
     *
     * @param player  目标玩家，为 null 时静默忽略
     * @param payload 要发的 payload
     * @return 真正交出发送才为 true；被通道守卫拦下为 false（调用方可据此计数与告警）
     */
    boolean sendToPlayer(ServerPlayer player, CustomPacketPayload payload);

    /**
     * 客户端向服务端发送 payload。非客户端环境（专用服务端）必须安全 no-op 并返回 false——
     * 这里的 no-op 是语义本身，不是占位实现：源线的调用点（{@code SRC/client/ClientWeatherHooks.java}
     * 的 {@code onChunkLoad(ChunkEvent.Load)} 里那句 {@code PacketDistributor.sendToServer(...)}）
     * 本身就只在客户端可达。
     *
     * <p>取证：NeoForge {@code PacketDistributor#sendToServer(CustomPacketPayload)}；
     * Fabric {@code ClientPlayNetworking#send(CustomPacketPayload)}。
     *
     * @param payload 要发的 payload
     * @return 已交出才为 true
     */
    boolean sendToServer(CustomPacketPayload payload);

    // ---------------------------------------------------------------------------------------------
    // 命令
    // ---------------------------------------------------------------------------------------------

    /**
     * 注册服务端命令（{@code /weather} 及其子树）。可以在任何时刻调用；命令注册窗口已过时会立刻注册到
     * 当前分发器（用于 {@code /reload} 之外的补注册），否则排队等窗口打开。
     *
     * <p>取证：NeoForge {@code RegisterCommandsEvent#getDispatcher()}（GAME 总线，
     * 取证：加载器 sources jar 里 {@code RegisterCommandsEvent} 属 {@code GameEvent}，
     * 提供 {@code getDispatcher()} 与 {@code getSelection()}）；Fabric
     * {@code CommandRegistrationCallback.EVENT}，回调签名
     * {@code register(CommandDispatcher<CommandSourceStack>, CommandBuildContext, Commands.CommandSelection)}
     * ——事件字段名是 {@code EVENT}，不是 1.21.x 常见的 {@code COMMAND_REGISTRATION}（已核实）。
     *
     * <p>两侧的分发器与来源类型都是原版 {@code com.mojang.brigadier.CommandDispatcher} /
     * {@code net.minecraft.commands.CommandSourceStack}，所以领域代码只需交出「往这个分发器上挂节点」的动作。
     *
     * @param registrar 命令挂载回调
     */
    void registerCommand(CommandRegistrar registrar);

    /**
     * 往服务端命令分发器上挂节点。
     *
     * <p>类型是 Brigadier 原版泛型分发器（NeoForge 的 {@code RegisterCommandsEvent#getDispatcher()} 与
     * Fabric 的 {@code CommandRegistrationCallback} 首参同为
     * {@code CommandDispatcher<CommandSourceStack>}，已核实），因此领域代码可以完全共用一棵命令树。
     */
    @FunctionalInterface
    interface CommandRegistrar {
        void register(CommandDispatcher<CommandSourceStack> dispatcher);
    }

    // ---------------------------------------------------------------------------------------------
    // 世界与区块生命周期
    // ---------------------------------------------------------------------------------------------

    /**
     * 订阅区块加载。<b>红线约束</b>：回调内不得做任何会触发区块加载的世界访问（源线
     * {@code SRC/client/ClientWeatherHooks.java} 的 {@code onChunkLoad(ChunkEvent.Load)} 方法头注释
     * 已把这条写明——「只读玩家坐标/区块坐标并发包，不做任何会引发区块加载的世界操作，避免死锁」），
     * 本线在这里同样只做记录与预算入队。
     *
     * <p>取证：NeoForge {@code ChunkEvent.Load extends ChunkEvent<LevelChunk>} 且带
     * {@code isNewChunk()}（取证：加载器 sources jar 里 {@code ChunkEvent.Load extends ChunkEvent<LevelChunk>}
     * 并重写 {@code getLevel()}，GAME 总线）；Fabric
     * {@code ServerChunkEvents.CHUNK_LOAD} 的回调是
     * {@code onChunkLoad(ServerLevel, LevelChunk, boolean)}。两者都能给出「哪个世界、哪个区块」，
     * 因此这里把事件摊平成 {@code (ServerLevel, LevelChunk)}。
     *
     * <p>刻意不把那个布尔位放进签名：NeoForge 侧它是「是否新区块」，Fabric 侧同名布尔位的确切含义本轮
     * 未逐字核实，宁可少给一个参数，也不给一个语义可能随加载器漂移的参数。
     *
     * @param listener 区块加载回调
     */
    void onChunkLoad(ChunkListener listener);

    /** 订阅区块卸载。NeoForge {@code ChunkEvent.Unload}；Fabric {@code ServerChunkEvents.CHUNK_UNLOAD}
     *  （回调 {@code onChunkUnload(ServerLevel, LevelChunk)}）。语义同上：只摊平成世界与区块。 */
    void onChunkUnload(ChunkListener listener);

    /** 区块生命周期回调（加载与卸载共用形状）。 */
    @FunctionalInterface
    interface ChunkListener {
        /**
         * @param level 服务端世界（两侧实现都已把 {@code Level}/{@code LevelAccessor} 收窄过，
         *              非 {@link ServerLevel} 的情况不会回调）
         * @param chunk 目标区块
         */
        void onChunk(ServerLevel level, LevelChunk chunk);
    }

    /**
     * 订阅世界卸载（清缓存用；源线 {@code LoadedChunks.onLevelUnload} 就是这个用途，
     * 卸载时不得把世界重新塞回引用表）。
     *
     * <p>取证：NeoForge {@code LevelEvent.Unload}，其基类访问器是
     * {@code LevelAccessor getLevel()}（取证：加载器 sources jar 里 {@code LevelEvent} 是抽象基类，
     * 持有 {@code protected final LevelAccessor level}，Load/Touch/Unload 三个子类继承它，GAME 总线）；
     * Fabric {@code ServerLevelEvents.UNLOAD}，回调 {@code onLevelUnload(MinecraftServer, ServerLevel)}
     * （1.21.1 的 {@code ServerWorldEvents} 在 26.3 已随 World→Level 改名）。
     *
     * @param listener 世界卸载回调
     */
    void onLevelUnload(LevelListener listener);

    /** 世界生命周期回调。 */
    @FunctionalInterface
    interface LevelListener {
        /** @param level 正在卸载的服务端世界 */
        void onLevelUnload(ServerLevel level);
    }

    /**
     * 订阅服务端启动完成（源线在此重算缓存与写每存档配置种子，见
     * {@code SRC/Localizedrain.java} mod 构造期里那个 {@code ServerStartedEvent} 监听器）。
     *
     * <p>取证：NeoForge {@code ServerStartedEvent#getServer()}；Fabric
     * {@code ServerLifecycleEvents.SERVER_STARTED}（回调 {@code onStarted(MinecraftServer)}）。
     *
     * @param listener 启动完成回调
     */
    void onServerStarted(ServerListener listener);

    /** 订阅服务端停止（清全局缓存；源线在 {@code ServerStoppedEvent} 里做全套 reset）。 */
    void onServerStopped(ServerListener listener);

    /** 服务端生命周期回调。 */
    @FunctionalInterface
    interface ServerListener {
        /** @param server 刚启动完成／正在停止的服务端 */
        void onServer(MinecraftServer server);
    }

    /**
     * 订阅数据包内容同步完成，用于刷新「本地注册表镜像」。
     *
     * <p>源线依赖 NeoForge {@code OnDatapackSyncEvent}，并用 {@code event.getPlayer() == null}
     * 区分「{@code /reload} 后的全服重同步」与「单个玩家进服同步」
     * （{@code SRC/Localizedrain.java} mod 构造期里那个 {@code OnDatapackSyncEvent} 监听器）
     * ——这条区分必须保留，它决定联机时已在线客户端是否
     * 会被提示重新连接。
     *
     * <p>Fabric 没有单一等价事件（已核实），组合方案：
     * {@code ServerLifecycleEvents.SYNC_DATA_PACK_CONTENTS(ServerPlayer, boolean joined)} 承担逐玩家分支，
     * {@code ServerLifecycleEvents.END_DATA_PACK_RELOAD(MinecraftServer, CloseableResourceManager, boolean)}
     * 承担 {@code player == null} 分支。语义与 NeoForge 的 {@code OnDatapackSyncEvent} <b>近似而非严格相等</b>
     * （{@code END_DATA_PACK_RELOAD} 在重载失败时不触发，且首帧 {@code isInitial} 取值需区分），
     * 差异进台账 P1-A5。
     *
     * @param listener 同步完成回调
     */
    void onDatapackSync(DatapackSyncListener listener);

    /** 数据包同步回调。 */
    @FunctionalInterface
    interface DatapackSyncListener {
        /**
         * @param server 服务端
         * @param player 正在同步的玩家；{@code null} 表示这是一次全局重载（{@code /reload}）后的重同步
         */
        void onSync(MinecraftServer server, ServerPlayer player);
    }

    /**
     * 订阅标签（tag）重载完成。源线用它失效 biome filter 与 wind resolver
     * （{@code SRC/Localizedrain.java} mod 构造期里 {@code TagsUpdatedEvent} 监听器做的两条失效调用）。
     *
     * <p>取证：NeoForge {@code TagsUpdatedEvent}（GAME 总线）；Fabric
     * {@code CommonLifecycleEvents.TagsLoaded.onTagsLoaded(RegistryAccess, boolean)}。
     * 两者都能给出重载后的 {@code net.minecraft.core.RegistryAccess}，故签名只带它。
     *
     * @param listener 标签重载回调
     */
    void onTagsReload(TagsReloadListener listener);

    /** 标签重载回调。 */
    @FunctionalInterface
    interface TagsReloadListener {
        /**
         * @param registries 重载后的注册表访问
         * @param clientSide 这次重载发生在客户端（客户端资源同步）还是服务端
         */
        void onTagsLoaded(RegistryAccess registries, boolean clientSide);
    }

    // ---------------------------------------------------------------------------------------------
    // 内置数据包（预设）
    // ---------------------------------------------------------------------------------------------

    /**
     * 把模组 jar 内嵌的数据包目录挂载为内置数据包。源线用它挂 {@code builtin_datapacks/weather_presets}
     * （{@code SRC/BuiltinPresetDatapack.java} 的 {@code onAddPackFinders(AddPackFindersEvent)}，
     * 其 {@code PACK_LOCATION} 常量指向 {@code builtin_datapacks/weather_presets}），
     * 并让包位置为 {@code Pack.Position.BOTTOM} 以便用户数据包覆盖。
     *
     * <p><b>必须在 mod 构造／初始化阶段调用。</b>
     *
     * <p>取证：NeoForge 26.3 仍有 {@code net.neoforged.neoforge.event.AddPackFindersEvent}（MOD 总线，
     * {@code implements IModBusEvent}），其
     * {@code addPackFinders(Identifier packLocation, PackType, Component, PackSource, boolean alwaysActive,
     * Pack.Position)} 与源线用法一一对应，只是标识符类型换成 {@code Identifier}；它内部要求
     * {@code packLocation.getNamespace()} 是一个已装载 mod id（取证：加载器 sources jar 里
     * {@code AddPackFindersEvent#addPackFinders} 不满足该前置条件时抛 {@code IllegalArgumentException}）。
     * Fabric 对应 {@code ResourceLoader.get(PackType).registerBuiltinPack(Identifier id, String path,
     * ModContainer, Component title, PackActivationType)}（fabric-resource-loader-v1 3.1.4，
     * {@code @ApiStatus.NonExtendable}；旧的 {@code ResourceManagerHelper} 整套已
     * {@code @Deprecated}，不作为新钩子的底座）。
     *
     * <p><b>{@code required} 的两侧映射表（D84 定稿，P1-A6 的 required 侧自此闭合）</b>：
     * <pre>{@code
     * required=false  Fabric    PackActivationType.DEFAULT_ENABLED   默认启用、用户仍可在数据包列表里关掉
     *                 NeoForge  PackSource.BUILT_IN + alwaysActive=false
     *                            （BUILT_IN.shouldAddAutomatically()=true ⇒ 新世界自动选中；
     *                              alwaysActive=false ⇒ 用户能关掉）  —— 与左列同档，无需改动
     * required=true   Fabric    PackActivationType.ALWAYS_ENABLED    默认启用、不可关
     *                 NeoForge  alwaysActive=true                    强制常驻、不可关
     * }</pre>
     *
     * <p>Fabric 的三态里本线<b>只用后两态</b>：{@code NORMAL} 的语义是「只注册进仓库、默认不启用」，
     * 在 26.3 的 fabric-resource-loader-v1 上会把内置预设包变成「注册成功但新世界从不启用」，
     * 因此 {@code required=false} 曾映射到 {@code NORMAL} 属实现缺陷而非语义选择（现改
     * {@code DEFAULT_ENABLED}）。第三态将来若确有需要（例如做「随包分发但默认关闭」的可选内容），
     * NeoForge 侧不能只写 {@code alwaysActive=false} —— 那仍是自动启用档，必须另找一个
     * {@code shouldAddAutomatically()} 为 {@code false} 的 {@code PackSource} 才等价。</p>
     *
     * <p><b>P1-A6 仍成立的部分</b>：Fabric 的 {@code PackActivationType} 只表达「启用强度」，
     * <b>没有包序位置概念</b>，因此 {@code Pack.Position.BOTTOM} 在 Fabric 侧无法等价表达——
     * 用户数据包能否覆盖内置预设要在 Fabric 上实测确认（进实机清单）。本方法照原样收下
     * {@code position} 并在 Fabric 实现里仅用于日志，不做假承诺。
     *
     * @param packPath   jar 内相对 {@code resources/} 的包路径，命名空间必须是本模组 id
     * @param title      包选择界面显示的标题
     * @param position   期望的包优先级（仅 NeoForge 生效，见上）
     * @param required   是否强制常驻启用：{@code true} = 默认启用且用户关不掉；
     *                   {@code false} = 默认启用但用户可关（NeoForge 的 {@code alwaysActive}；
     *                   Fabric 映射为 {@code ALWAYS_ENABLED}/{@code DEFAULT_ENABLED}，
     *                   两侧逐档对应见上面的映射表）
     */
    void registerBuiltinDatapack(Identifier packPath,
                                 net.minecraft.network.chat.Component title,
                                 net.minecraft.server.packs.repository.Pack.Position position,
                                 boolean required);

    /**
     * 内置数据包的挂载结果。F-2 的 fail-closed 判据：调用方（如
     * {@code weather/BuiltinPresetDatapack}）与诊断输出据此区分「已挂上」与「只是请求过」。
     *
     * <p>两侧语义一致（这是硬要求，取值定义对本方法是穷举的）：
     * <ul>
     *   <li>Fabric：{@code ResourceLoader.registerBuiltinPack} 是同步的，返回 {@code true} 立即
     *       {@link #MOUNTED}、{@code false} 立即 {@link #FAILED}；命名空间不是已装载 mod 也记
     *       {@link #FAILED}。<b>不会出现 {@link #PENDING}。</b></li>
     *   <li>NeoForge：注册请求排进队列，等 {@code AddPackFindersEvent(SERVER_DATA)} 冲刷才有结论；
     *       冲刷前是 {@link #PENDING}，冲刷时逐个包 {@code try/catch}——单个包失败既不吞掉其余包，
     *       也不让「窗口已关闭」标志漏置位（那正是旧实现把请求丢进永不冲刷队列的 fail-open 路径），
     *       失败原因入日志并记 {@link #FAILED}。</li>
     * </ul>
     */
    enum BuiltinDatapackMount {
        /** 本模组从未请求挂载这个包。 */
        NOT_REQUESTED,
        /** 请求已受理、挂载窗口尚未到来（只有 NeoForge 会出现）。 */
        PENDING,
        /** 加载器已确认挂载成功。 */
        MOUNTED,
        /** 挂载失败或请求被丢弃——<b>不得</b>当作已注册继续跑。原因见
         *  {@link IPlatformHelper#getBuiltinDatapackMountDetail(Identifier)}。 */
        FAILED
    }

    /**
     * 查询某个内置数据包的挂载结果。任意线程、任意时刻安全，未登记过返回
     * {@link BuiltinDatapackMount#NOT_REQUESTED}。
     *
     * @param packPath 与 {@link #registerBuiltinDatapack} 相同的那个包路径
     * @return 挂载结果，永不为 null
     */
    BuiltinDatapackMount getBuiltinDatapackMount(Identifier packPath);

    /**
     * 挂载结果的可归因说明，供日志与 {@code debugReport()} 直接使用，不必回去翻启动日志。
     *
     * @param packPath 目标包路径
     * @return {@link BuiltinDatapackMount#FAILED} 时为失败原因；其余情况为 null（不编造占位串）
     */
    String getBuiltinDatapackMountDetail(Identifier packPath);
}
