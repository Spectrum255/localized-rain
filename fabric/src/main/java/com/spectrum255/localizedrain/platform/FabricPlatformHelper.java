package com.spectrum255.localizedrain.platform;

import com.spectrum255.localizedrain.Constants;
import com.spectrum255.localizedrain.platform.network.LrNetworkProtocol;
import com.spectrum255.localizedrain.platform.render.DeviceClass;
import com.spectrum255.localizedrain.platform.render.GraphicsApi;
import com.spectrum255.localizedrain.platform.render.GraphicsApiPreference;
import com.spectrum255.localizedrain.platform.render.RenderBackendInfo;
import com.spectrum255.localizedrain.platform.render.RenderBackendProbe;
import com.spectrum255.localizedrain.platform.render.RenderBackendReader;
import com.spectrum255.localizedrain.platform.services.DatapackRegistryLayer;
import com.spectrum255.localizedrain.platform.services.IPlatformHelper;
import com.spectrum255.localizedrain.platform.services.PayloadDirection;
import com.spectrum255.localizedrain.platform.services.PlayPayloadContext;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.CommonLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.registry.DynamicRegistries;
import net.fabricmc.fabric.api.modprotocol.v1.ModProtocolRegistry;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.fabricmc.fabric.api.resource.v1.pack.PackActivationType;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.serialization.Codec;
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
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Fabric 侧平台实现。加载器事实来源：fabric-loader 0.20.1 与 fabric-api 0.170.0+26.3
 * （所有签名都取自本机 jar 的 {@code javap}，见各方法注释）。
 *
 * <p><b>与 NeoForge 侧的结构差异</b>：Fabric 的注册入口在 mod 初始化期就已经全部打开
 * （{@code PayloadTypeRegistry}、{@code DynamicRegistries}、各 {@code Event#register} 都是即时生效），
 * 所以本类<b>不做排队</b>，调用即注册；NeoForge 侧因为注册窗口挂在 MOD 总线事件上，必须排队。
 * 这个不对称是加载器决定的，不是实现风格差异。
 *
 * <p><b>客户端类隔离</b>：{@code ClientPlayNetworking} / {@code ClientWeatherHooks} 一类只能被
 * {@link #isClient()} 为真时才会加载到的嵌套类持有。专用服务端上这些类不在会话里
 * （Fabric 的 client 模块在 dev 环境可解析、生产环境按 {@code environment: client} 分发），
 * 所以任何客户端调用都走 {@link ClientNetworking}，避免本类校验时把客户端类型拉进来。
 * 同一规则适用于 G2-P3 迁进来的渲染后端读取器：实现体在 {@code ClientRenderBackendReader}，
 * 只在 {@code client == true} 时被引用与加载，详见
 * {@code common/.../platform/render/RenderBackendReader} 的取证。
 */
public class FabricPlatformHelper implements IPlatformHelper {

    private final List<CommandRegistrar> commandRegistrars = new CopyOnWriteArrayList<>();
    private final List<Runnable> configReloadListeners = new CopyOnWriteArrayList<>();
    private final List<ChunkListener> chunkLoadListeners = new CopyOnWriteArrayList<>();
    private final List<ChunkListener> chunkUnloadListeners = new CopyOnWriteArrayList<>();
    private final List<LevelListener> levelUnloadListeners = new CopyOnWriteArrayList<>();
    private final List<ServerListener> serverStartedListeners = new CopyOnWriteArrayList<>();
    private final List<ServerListener> serverStoppedListeners = new CopyOnWriteArrayList<>();
    private final List<DatapackSyncListener> datapackSyncListeners = new CopyOnWriteArrayList<>();
    private final List<TagsReloadListener> tagsReloadListeners = new CopyOnWriteArrayList<>();
    private final boolean client;

    /**
     * F-2 的挂载台账：包路径 → 结果。Fabric 侧同步登记，因此不会出现 {@link BuiltinDatapackMount#PENDING}。
     * 与 NeoForge 侧同名机制语义一致（两侧都提供 getBuiltinDatapackMount / …Detail）。
     */
    private final Map<Identifier, BuiltinDatapackMount> builtinPackMounts = new ConcurrentHashMap<>();
    private final Map<Identifier, String> builtinPackDetails = new ConcurrentHashMap<>();

    /** 无参构造：{@link Services} 用 {@code ServiceLoader} 反射实例化，必须有这个构造器。 */
    public FabricPlatformHelper() {
        this.client = FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT;
        registerLifecycleBridges();
        registerProtocolGuard();
        registerRenderBackendReader();
    }

    // ---------------------------------------------------------------------------------------------
    // 身份与环境
    // ---------------------------------------------------------------------------------------------

    @Override
    public String getPlatformName() {
        return "Fabric";
    }

    @Override
    public boolean isModLoaded(String modId) {
        return FabricLoader.getInstance().isModLoaded(modId);
    }

    @Override
    public boolean isDevelopmentEnvironment() {
        return FabricLoader.getInstance().isDevelopmentEnvironment();
    }

    @Override
    public boolean isClient() {
        return this.client;
    }

    @Override
    public boolean isDedicatedServer() {
        // Fabric 只有 CLIENT / SERVER 两种 EnvType（javap 确认常量表），没有「集成客户端」概念，
        // 集成服务端在 Fabric 上同样是 CLIENT 环境，因此这里等价于 SERVER。
        return !this.client;
    }

    @Override
    public Optional<String> getModVersion(String modId) {
        return FabricLoader.getInstance().getModContainer(modId)
                .map(container -> container.getMetadata().getVersion().getFriendlyString());
    }

    // ---------------------------------------------------------------------------------------------
    // 配置
    // ---------------------------------------------------------------------------------------------

    @Override
    public Path getConfigDirectory() {
        // 用 getConfigDir():Path，不用同名的 File 旧方法（后者已 @Deprecated）。
        return FabricLoader.getInstance().getConfigDir();
    }

    @Override
    public void onConfigReload(Runnable listener) {
        this.configReloadListeners.add(listener);
    }

    // ---------------------------------------------------------------------------------------------
    // 数据包注册表
    // ---------------------------------------------------------------------------------------------

    @Override
    public <T> void registerDatapackRegistry(ResourceKey<? extends Registry<T>> registryKey,
                                            Codec<T> elementCodec,
                                            Codec<T> networkCodec,
                                            DatapackRegistryLayer layer) {
        switch (layer) {
            case WORLD -> {
                if (networkCodec == null) {
                    DynamicRegistries.register(registryKey, elementCodec);
                } else {
                    DynamicRegistries.registerSynced(registryKey, elementCodec, networkCodec);
                }
            }
            case RELOADABLE -> {
                if (networkCodec != null) {
                    // 台账 P1-A3：registerReloadable 只有 (key, codec)，没有同步编解码器重载，
                    // 自定义同步 codec 在可重载层无处安放。这里不静默丢掉 networkCodec，
                    // 而是显式说明降级为原版默认同步，让调用方能从日志里看出差异。
                    Constants.LOG.warn("数据包注册表 {} 要求 RELOADABLE 层并带自定义 networkCodec，"
                            + "Fabric 的 registerReloadable 无该重载，本次按原版默认同步处理", registryKey);
                }
                DynamicRegistries.registerReloadable(registryKey, elementCodec);
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // 播放阶段 payload
    // ---------------------------------------------------------------------------------------------

    @Override
    public <T extends CustomPacketPayload> void registerPlayPayload(CustomPacketPayload.Type<T> type,
                                                                   StreamCodec<? super RegistryFriendlyByteBuf, T> codec,
                                                                   PayloadDirection direction,
                                                                   PayloadHandler<T> handler) {
        switch (direction) {
            case S2C -> {
                PayloadTypeRegistry.clientboundPlay().register(type, codec);
                if (this.client) {
                    ClientNetworking.registerClientReceiver(type, handler);
                }
            }
            case C2S -> {
                PayloadTypeRegistry.serverboundPlay().register(type, codec);
                ServerPlayNetworking.registerGlobalReceiver(type, (payload, context) ->
                        handler.handle(payload, new FabricServerPayloadContext(context)));
            }
        }
    }

    @Override
    public boolean hasSendChannel(ServerPlayer player, Identifier channelId) {
        return ServerPlayNetworking.canSend(player, channelId);
    }

    @Override
    public boolean sendToPlayer(ServerPlayer player, CustomPacketPayload payload) {
        if (player == null || !hasSendChannel(player, payload.type().id())) {
            return false;
        }
        ServerPlayNetworking.send(player, payload);
        return true;
    }

    @Override
    public boolean sendToServer(CustomPacketPayload payload) {
        // 非客户端安全 no-op 是本方法的语义（专用服务端根本不该走到这里），不是占位实现。
        if (!this.client || payload == null) {
            return false;
        }
        return ClientNetworking.sendToServer(payload);
    }

    // ---------------------------------------------------------------------------------------------
    // 命令
    // ---------------------------------------------------------------------------------------------

    @Override
    public void registerCommand(CommandRegistrar registrar) {
        this.commandRegistrars.add(registrar);
    }

    // ---------------------------------------------------------------------------------------------
    // 世界 / 区块 / 标签 / 数据包同步
    // ---------------------------------------------------------------------------------------------

    @Override
    public void onChunkLoad(ChunkListener listener) {
        this.chunkLoadListeners.add(listener);
    }

    @Override
    public void onChunkUnload(ChunkListener listener) {
        this.chunkUnloadListeners.add(listener);
    }

    @Override
    public void onLevelUnload(LevelListener listener) {
        this.levelUnloadListeners.add(listener);
    }

    @Override
    public void onServerStarted(ServerListener listener) {
        this.serverStartedListeners.add(listener);
    }

    @Override
    public void onServerStopped(ServerListener listener) {
        this.serverStoppedListeners.add(listener);
    }

    @Override
    public void onDatapackSync(DatapackSyncListener listener) {
        this.datapackSyncListeners.add(listener);
    }

    @Override
    public void onTagsReload(TagsReloadListener listener) {
        this.tagsReloadListeners.add(listener);
    }

    // ---------------------------------------------------------------------------------------------
    // 内置数据包
    // ---------------------------------------------------------------------------------------------

    @Override
    public void registerBuiltinDatapack(Identifier packPath,
                                       Component title,
                                       Pack.Position position,
                                       boolean required) {
        // 台账 P1-A6：Pack.Position 在 Fabric 无对应概念，只用于日志。
        // F-2：本方法是同步的，出口只有 MOUNTED / FAILED 两种，因此不写 PENDING（与接口注释一致）。
        String namespace = packPath.getNamespace();
        Optional<net.fabricmc.loader.api.ModContainer> container = FabricLoader.getInstance().getModContainer(namespace);
        if (container.isEmpty()) {
            markBuiltinPackFailed(packPath, "命名空间 " + namespace + " 不是已装载的 mod");
            Constants.LOG.error("内置数据包 {} 的命名空间 {} 不是已装载的 mod，挂载跳过；"
                    + "请确认 fabric.mod.json 的 id 与数据包路径一致", packPath, namespace);
            return;
        }
        // D84：required=false 必须映射到 DEFAULT_ENABLED，不能是 NORMAL。
        // 依据（钉版 fabric-resource-loader-v1 3.1.4 的 javap -p -c 静态复核，主管第廿七轮现读）：
        //   isEnabledByDefault() == (this == DEFAULT_ENABLED || this == ALWAYS_ENABLED)，
        //   而 MinecraftServerMixin#onCheckDisabled 以 @Redirect 把原版
        //   PackSource#shouldAddAutomatically 的判定替换成 !activationType.isEnabledByDefault()，
        //   于是 NORMAL 的内置 mod 包在<新世界>里直接进 disabled 列表 —— 注册成功但从不启用，
        //   weather_type / storm_profile 与其标签全部缺席（P0 等价断裂）。
        //   DEFAULT_ENABLED 才是「默认启用且用户仍可在数据包列表里关掉」的那一档，
        //   与 NeoForge 侧 PackSource.BUILT_IN（shouldAddAutomatically=true）+ alwaysActive=false 同档。
        // 不在调用点改 required=true（→ALWAYS_ENABLED）：那会把「用户可关」这层语义一起抹掉，
        // 并把 IPlatformHelper 的三态映射压扁成两态（裁决理由见接口注释的映射表）。
        PackActivationType activation = required
                ? PackActivationType.ALWAYS_ENABLED : PackActivationType.DEFAULT_ENABLED;
        boolean added;
        try {
            added = ResourceLoader.registerBuiltinPack(packPath, packPath.getPath(), container.get(), title, activation);
        } catch (Throwable failure) {
            // F-2 fail-closed：异常也要落台账，再原样抛出——让启动崩在看得见的位置，
            // 比让领域代码以为「已注册」然后在数据包仓库里拿到 null 更好归因。
            markBuiltinPackFailed(packPath, "registerBuiltinPack 抛出 "
                    + failure.getClass().getName() + ": " + failure.getMessage());
            Constants.LOG.error("Fabric 内置数据包 {} 挂载抛出异常，已记为 FAILED", packPath, failure);
            throw failure;
        }
        if (!added) {
            markBuiltinPackFailed(packPath, "ResourceLoader.registerBuiltinPack 返回 false（包未进入仓库）");
            Constants.LOG.error("Fabric ResourceLoader.registerBuiltinPack 返回 false：内置数据包 {} 未挂载"
                    + "（期望包序 {}，本加载器无包序概念）", packPath, position);
            return;
        }
        this.builtinPackMounts.put(packPath, BuiltinDatapackMount.MOUNTED);
        this.builtinPackDetails.remove(packPath);
        Constants.LOG.info("已挂载内置数据包 {}（path={}, activation={}, 期望位置 {}）",
                packPath, packPath.getPath(), activation, position);
    }

    @Override
    public BuiltinDatapackMount getBuiltinDatapackMount(Identifier packPath) {
        BuiltinDatapackMount mount = this.builtinPackMounts.get(packPath);
        return mount == null ? BuiltinDatapackMount.NOT_REQUESTED : mount;
    }

    @Override
    public String getBuiltinDatapackMountDetail(Identifier packPath) {
        return this.builtinPackDetails.get(packPath);
    }

    private void markBuiltinPackFailed(Identifier packPath, String reason) {
        this.builtinPackMounts.put(packPath, BuiltinDatapackMount.FAILED);
        this.builtinPackDetails.put(packPath, reason);
    }

    // ---------------------------------------------------------------------------------------------
    // 渲染后端读取器（G2-P3 从 common 迁入，只在客户端加载）
    // ---------------------------------------------------------------------------------------------

    /**
     * 把后端读取体注册进 common 的调度器。只在 {@code client == true} 时执行，所以本构造器所在的
     * 服务端路径不会解析 {@link ClientRenderBackendReader}，也就不会解析它引用的 blaze3d /
     * renderpearl / client 类——这正是这批类在 26.3 专用服务端 jar 里整体缺失时的安全边界。
     */
    private void registerRenderBackendReader() {
        if (this.client) {
            RenderBackendProbe.registerReader(new ClientRenderBackendReader());
        }
    }

    /**
     * Fabric 侧的渲染后端读取实现，与 {@code NeoForgePlatformHelper.ClientRenderBackendReader}
     * <b>逐行一致</b>（读的是原版 {@code renderpearl}，与加载器无关）。两份拷贝是「common 不得静态引用
     * 渲染实现类」与「本线还没有 client 源集」两条约束相交后的必然结果，改动必须同步两侧：
     * 同步判据是「两份类体去注释、去空白后逐字符相同」，任一侧单独改就是双端渲染不一致的隐因。
     * 读取约束与取证单一出处见 {@code RenderBackendProbe} 的类注释。
     */
    private static final class ClientRenderBackendReader implements RenderBackendReader {

        @Override
        public RenderBackendInfo read() {
            com.mojang.renderpearl.api.device.DeviceInfo deviceInfo;
            try {
                com.mojang.renderpearl.api.device.GpuDevice device =
                        com.mojang.blaze3d.systems.RenderSystem.tryGetDevice();
                if (device == null) {
                    // 渲染器尚未初始化（早期 mod 构造阶段），交给调用方折成 UNKNOWN + note。
                    return RenderBackendInfo.unknown("RenderSystem.tryGetDevice() 返回 null，渲染器尚未初始化");
                }
                deviceInfo = device.getDeviceInfo();
            } catch (Throwable failure) {
                return RenderBackendInfo.unknown("读取 renderpearl 设备信息失败: "
                        + failure.getClass().getName() + ": " + failure.getMessage());
            }
            return new RenderBackendInfo(
                    GraphicsApi.fromBackendName(deviceInfo.backendName()),
                    deviceInfo.backendName(),
                    deviceInfo.name(),
                    deviceInfo.vendorName(),
                    deviceInfo.driverInfo(),
                    DeviceClass.fromVanillaName(deviceInfo.type() == null ? null : deviceInfo.type().name()),
                    readPreference(),
                    null);
        }

        /** 偏好读不到只降级为 {@link GraphicsApiPreference#UNAVAILABLE}，不影响后端本身的判定。 */
        private GraphicsApiPreference readPreference() {
            try {
                net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
                if (client == null || client.options == null) {
                    return GraphicsApiPreference.UNAVAILABLE;
                }
                net.minecraft.client.OptionInstance<net.minecraft.client.PreferredGraphicsApi> option =
                        client.options.preferredGraphicsBackend();
                net.minecraft.client.PreferredGraphicsApi value = option == null ? null : option.get();
                // 同时接受枚举名（VULKAN）与序列化名（vulkan），见 GraphicsApiPreference.fromVanillaName。
                return GraphicsApiPreference.fromVanillaName(value == null ? null : value.name());
            } catch (Throwable failure) {
                return GraphicsApiPreference.UNAVAILABLE;
            }
        }
    }


    // ---------------------------------------------------------------------------------------------
    // 内部：事件桥接
    // ---------------------------------------------------------------------------------------------

    /** 把列表里的监听器接到 Fabric 事件上，一次性完成，避免每个订阅者重复 register 同一个事件。 */
    private void registerLifecycleBridges() {
        CommandRegistrationCallback.EVENT.register(
                (CommandDispatcher<CommandSourceStack> dispatcher,
                 CommandBuildContext buildContext,
                 Commands.CommandSelection selection) ->
                        this.commandRegistrars.forEach(registrar -> registrar.register(dispatcher)));

        ServerChunkEvents.CHUNK_LOAD.register(
                (ServerLevel level, LevelChunk chunk, boolean var3) ->
                        this.chunkLoadListeners.forEach(listener -> listener.onChunk(level, chunk)));
        ServerChunkEvents.CHUNK_UNLOAD.register(
                (ServerLevel level, LevelChunk chunk) ->
                        this.chunkUnloadListeners.forEach(listener -> listener.onChunk(level, chunk)));
        ServerLevelEvents.UNLOAD.register(
                (MinecraftServer server, ServerLevel level) ->
                        this.levelUnloadListeners.forEach(listener -> listener.onLevelUnload(level)));

        ServerLifecycleEvents.SERVER_STARTED.register(
                (MinecraftServer server) -> this.serverStartedListeners.forEach(listener -> listener.onServer(server)));
        ServerLifecycleEvents.SERVER_STOPPED.register(
                (MinecraftServer server) -> this.serverStoppedListeners.forEach(listener -> listener.onServer(server)));

        // 数据包同步：逐玩家分支（玩家进服）与全局分支（/reload）分别来自两个事件，
        // 与 NeoForge 的 OnDatapackSyncEvent(getPlayer()==null) 口径对齐；差异见台账 P1-A5。
        ServerLifecycleEvents.SYNC_DATA_PACK_CONTENTS.register(
                (ServerPlayer player, boolean joined) -> this.datapackSyncListeners.forEach(listener ->
                        listener.onSync(player.level().getServer(), player)));
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register(
                (MinecraftServer server,
                 net.minecraft.server.packs.resources.CloseableResourceManager manager,
                 boolean success) -> {
                    if (!success) {
                        // NeoForge 的 OnDatapackSyncEvent 在重载失败时不会走到同步，这里同样不通知，
                        // 否则会用残缺注册表刷镜像。
                        Constants.LOG.warn("Fabric END_DATA_PACK_RELOAD 报告重载失败，跳过数据包同步回调");
                        return;
                    }
                    this.datapackSyncListeners.forEach(listener -> listener.onSync(server, null));
                    this.configReloadListeners.forEach(Runnable::run);
                });

        CommonLifecycleEvents.TAGS_LOADED.register(
                (RegistryAccess registries, boolean clientSide) ->
                        this.tagsReloadListeners.forEach(listener -> listener.onTagsLoaded(registries, clientSide)));

        // 配置热重载在 Fabric 没有加载器级事件，退化为「服务端启动完成 + 数据包重载完成」两个时刻。
        ServerLifecycleEvents.SERVER_STARTING.register(
                (MinecraftServer server) -> this.configReloadListeners.forEach(Runnable::run));
    }

    /**
     * Fabric 侧的网络协议守卫：用 {@code fabric-mod-protocol-api-v1} 登记本模组的 play 协议，
     * 让对端能「看见」双方协商到哪个协议版本，但<b>不</b>由加载器决定要不要断线。
     *
     * <p><b>五个实参的口径（台账 C-43，取 F-α）</b>：{@code version} 仍传
     * {@link LrNetworkProtocol#PLAY_PROTOCOL}——它是 {@code ServerStatus} 展示与将来应用级比对的
     * 唯一数据来源；{@code requireOnClient} / {@code requireOnServer} 传空串。空串在这个 API 里的语义是
     * 「不检查」（非空才同时强制「对端必须上报」+「谓词必须为真」），效果等同 NeoForge 侧 payload
     * registrar 上的 {@code .optional()}，也与源线 1.21.1 的口径一致（D1 要求两侧对称）。
     * 这是<b>刻意的宽松，不是漏实现</b>：非空 requirement 会让没装本模组的原版 / 裸 Fabric 客户端与
     * 专用服务端在配置阶段就被判不兼容并双向踢线，违背「没装本模组也能进服、只是没有天气同步」的既有
     * 承诺（D7 与硬规则 5）。备选方案 F-β（只放宽一侧）与 F-γ（改 version）已否决，取舍结论登记为台账条目
     * C-43（取 F-α）；本轮只动宽松度，三条版本标尺一律不升号（D3）。
     *
     * <p><b>放宽之后的退路</b>：模组之间的协议差异不再由加载器拦，回到 common 侧 {@code LrNetwork} 的
     * {@code canSend} 发送守卫与解码异常兜底——差异表现为「丢包 + 告警」，不是「掉线」。
     *
     * <p><b>两侧相等语义并不相同（措辞订正）</b>：本链的版本比较走 <b>Fabric Loader 的语义版本规则</b>，
     * 不是字面 {@code String.equals}——{@code "1"} 也接受 {@code "1.0"}；对端<b>完全没有上报</b>该协议时
     * 按「不满足」处理（所以旧口径若保留 requirement，缺模组必被踢）。NeoForge 侧才是字面 equals，
     * 见 {@code LrNetworkProtocol} 的类注释。
     *
     * <p><b>失败可见性</b>：登记失败（例如窗口已过 freeze）时记 ERROR 而不抛异常——启动期崩掉比少一层
     * 守卫更糟，但少了守卫必须看得见。这个 {@code catch} 只兜「登记本身失败」，
     * <b>不用它来伪装宽松度</b>：宽松度由上面两个空串实参表达。
     */
    private void registerProtocolGuard() {
        try {
            // 第 4、5 个实参（requireOnClient / requireOnServer）按 C-43 传空串 = 加载器不做兼容性判定；
            // 第 3 个实参 version 保持 LrNetworkProtocol#PLAY_PROTOCOL，勿一并清空，否则 ServerStatus 与应用级比对失去数据。
            ModProtocolRegistry.register(
                    Identifier.fromNamespaceAndPath(Constants.MOD_ID, LrNetworkProtocol.PROTOCOL_ID_PATH),
                    LrNetworkProtocol.PROTOCOL_DISPLAY_NAME,
                    LrNetworkProtocol.PLAY_PROTOCOL,
                    "",
                    "");
            Constants.LOG.info("已注册 Fabric 模组协议守卫（仅协商不判定，宽松度同 NeoForge optional）：{}",
                    LrNetworkProtocol.describe(getPlatformName()));
        } catch (Throwable failure) {
            Constants.LOG.error("Fabric 模组协议守卫注册失败，联机将缺少协议版本校验（P1-A4）", failure);
        }
    }

    /** {@code ServerPlayNetworking.Context} 的中立包装。 */
    private static final class FabricServerPayloadContext implements PlayPayloadContext {
        private final ServerPlayNetworking.Context context;

        FabricServerPayloadContext(ServerPlayNetworking.Context context) {
            this.context = context;
        }

        @Override
        public net.minecraft.world.entity.player.Player player() {
            return this.context.player();
        }

        @Override
        public void executeOnMainThread(Runnable task) {
            // Fabric 的播放期回调已在服务端线程，但切一次主线程不重复执行也不假设线程，
            // 与 NeoForge 的 enqueueWork 语义对齐。
            this.context.server().execute(task);
        }
    }

    /** 只被客户端路径引用，避免专用服务端在校验本类时加载客户端 networking。 */
    private static final class ClientNetworking {
        static <T extends CustomPacketPayload> void registerClientReceiver(CustomPacketPayload.Type<T> type,
                                                                          PayloadHandler<T> handler) {
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.registerGlobalReceiver(type,
                    (payload, context) -> handler.handle(payload, new FabricClientPayloadContext(context)));
        }

        static boolean sendToServer(CustomPacketPayload payload) {
            if (net.minecraft.client.Minecraft.getInstance().getConnection() == null) {
                return false;
            }
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(payload);
            return true;
        }
    }

    /** {@code ClientPlayNetworking.Context} 的中立包装。 */
    private static final class FabricClientPayloadContext implements PlayPayloadContext {
        private final net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.Context context;

        FabricClientPayloadContext(net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.Context context) {
            this.context = context;
        }

        @Override
        public net.minecraft.world.entity.player.Player player() {
            return this.context.player();
        }

        @Override
        public void executeOnMainThread(Runnable task) {
            this.context.client().execute(task);
        }
    }
}
