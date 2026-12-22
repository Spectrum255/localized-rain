package com.spectrum255.localizedrain.platform;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.serialization.Codec;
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
import java.util.function.Consumer;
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
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModLoadingContext;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLLoader;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;
import net.neoforged.neoforge.registries.NewDatapackRegistryEvent;

/**
 * NeoForge 侧平台实现。加载器事实来源：neoforge 26.3.0.119 + FancyModLoader 12.0.17
 * （全部签名取自本机 jar 的 {@code javap}，逐条见方法注释）。
 *
 * <p><b>为什么要排队</b>：NeoForge 把「注册 payload / 注册数据包注册表 / 挂载内置数据包」这三件事
 * 挂在 MOD 总线事件上（{@code RegisterPayloadHandlersEvent}、{@code NewDatapackRegistryEvent}、
 * {@code AddPackFindersEvent} 都 {@code implements IModBusEvent}，已核实），事件不提供时就拿不到
 * 注册器对象。而领域代码在 {@code CommonClass.init()} 里调用本类的 {@code register*} 时，这些事件
 * 可能还没轮到触发，也可能已经触发完。所以：
 * <ul>
 *   <li>本构造器里立刻订阅 MOD 总线（唯一可靠的时机——容器总线只在 mod 构造期可用）；</li>
 *   <li>事件触发时把队列全部冲刷掉，并把「已触发」置位；</li>
 *   <li>若某个 {@code register*} 在置位之后才被调用，立即记 ERROR 并仍尝试注册（payload 与数据包注册表
 *       走不到窗口就必然失效，静默丢注册是最难查的故障）。</li>
 * </ul>
 * GAME 总线（{@code NeoForge.EVENT_BUS}）上的事件没有这个限制，随时可订阅。
 *
 * <p><b>构造时机契约</b>：{@code Services.PLATFORM} 是 {@code ServiceLoader} 懒加载的，
 * 因此必须在 mod 构造期就访问一次它（见 {@code LocalizedRain} 构造器），否则这些订阅会晚于事件触发。
 */
public class NeoForgePlatformHelper implements IPlatformHelper {

    private final IEventBus modBus;
    private final IEventBus gameBus = NeoForge.EVENT_BUS;

    private final List<Consumer<PayloadRegistrar>> pendingPayloads = new CopyOnWriteArrayList<>();
    private final List<Consumer<NewDatapackRegistryEvent>> pendingDatapackRegistries = new CopyOnWriteArrayList<>();
    /** 排队中的内置包，带包路径以便 F-2 能把失败归因到具体包（{@link PendingBuiltinPack}）。 */
    private final List<PendingBuiltinPack> pendingBuiltinPacks = new CopyOnWriteArrayList<>();
    private final List<CommandRegistrar> commandRegistrars = new CopyOnWriteArrayList<>();
    private final List<Runnable> configReloadListeners = new CopyOnWriteArrayList<>();
    private final List<ChunkListener> chunkLoadListeners = new CopyOnWriteArrayList<>();
    private final List<ChunkListener> chunkUnloadListeners = new CopyOnWriteArrayList<>();
    private final List<LevelListener> levelUnloadListeners = new CopyOnWriteArrayList<>();
    private final List<ServerListener> serverStartedListeners = new CopyOnWriteArrayList<>();
    private final List<ServerListener> serverStoppedListeners = new CopyOnWriteArrayList<>();
    private final List<DatapackSyncListener> datapackSyncListeners = new CopyOnWriteArrayList<>();
    private final List<TagsReloadListener> tagsReloadListeners = new CopyOnWriteArrayList<>();

    /** 事件窗口是否已冲刷过，用于把「太晚的注册请求」暴露出来而不是静默丢弃。 */
    private boolean payloadWindowClosed;
    private boolean datapackRegistryWindowClosed;
    private boolean packFindersWindowClosed;

    /** F-2 的挂载台账：包路径 → 结果。冲刷前是 {@link BuiltinDatapackMount#PENDING}。 */
    private final Map<Identifier, BuiltinDatapackMount> builtinPackMounts = new ConcurrentHashMap<>();
    private final Map<Identifier, String> builtinPackDetails = new ConcurrentHashMap<>();

    /** 命令分发器在窗口打开后保留一份，让 {@link #registerCommand} 在窗口关闭后仍能立刻生效。 */
    private CommandDispatcher<CommandSourceStack> capturedDispatcher;

    /** 无参构造：{@link Services} 用 {@code ServiceLoader} 反射实例化，必须有这个构造器。 */
    public NeoForgePlatformHelper() {
        this.modBus = ModLoadingContext.get().getActiveContainer().getEventBus();
        subscribeModBus();
        subscribeGameBus();
        registerRenderBackendReader();
    }

    // ---------------------------------------------------------------------------------------------
    // 身份与环境
    // ---------------------------------------------------------------------------------------------

    @Override
    public String getPlatformName() {
        return "NeoForge";
    }

    @Override
    public boolean isModLoaded(String modId) {
        return net.neoforged.fml.ModList.get().isLoaded(modId);
    }

    @Override
    public boolean isDevelopmentEnvironment() {
        return !FMLLoader.getCurrent().isProduction();
    }

    @Override
    public boolean isClient() {
        // FMLEnvironment 在 26.3 只有 getDist()，原 dist 静态字段已不存在（javap 确认）。
        return FMLEnvironment.getDist().isClient();
    }

    @Override
    public boolean isDedicatedServer() {
        return FMLEnvironment.getDist().isDedicatedServer();
    }

    @Override
    public Optional<String> getModVersion(String modId) {
        return net.neoforged.fml.ModList.get().getModContainerById(modId)
                .map(container -> container.getModInfo().getVersion().toString());
    }

    // ---------------------------------------------------------------------------------------------
    // 配置
    // ---------------------------------------------------------------------------------------------

    @Override
    public Path getConfigDirectory() {
        // FMLPaths 只有 get()，没有 getPath()（javap 确认枚举常量 GAMEDIR/JIJ_CACHEDIR/MODSDIR/CONFIGDIR/FMLCONFIG）。
        return FMLPaths.CONFIGDIR.get();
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
        if (this.datapackRegistryWindowClosed) {
            Constants.LOG.error("registerDatapackRegistry({}) 在 NewDatapackRegistryEvent 之后被调用，"
                    + "该注册表不会进入数据包加载流程——请把调用挪到 mod 构造期", registryKey.identifier());
            return;
        }
        this.pendingDatapackRegistries.add(event -> {
            switch (layer) {
                case WORLD -> {
                    if (networkCodec == null) {
                        event.worldRegistry(asKey(registryKey), elementCodec);
                    } else {
                        event.worldRegistry(asKey(registryKey), elementCodec, networkCodec);
                    }
                }
                case RELOADABLE -> {
                    if (networkCodec != null) {
                        // 台账 P1-A3：reloadableRegistry 只有 (key, codec) 两个参数（javap 确认无三参重载），
                        // 与 Fabric 同样表达不了「可重载层 + 自定义同步 codec」。
                        Constants.LOG.warn("数据包注册表 {} 要求 RELOADABLE 层并带自定义 networkCodec，"
                                + "NeoForge 26.3 的 reloadableRegistry 无该重载，已按默认同步处理",
                                registryKey.identifier());
                    }
                    event.reloadableRegistry(asKey(registryKey), elementCodec);
                }
            }
        });
    }

    /** 仅为了把 {@code ResourceKey<? extends Registry<T>>} 适配到事件方法要的 {@code ResourceKey<Registry<T>>}。 */
    @SuppressWarnings("unchecked")
    private static <T> ResourceKey<Registry<T>> asKey(ResourceKey<? extends Registry<T>> key) {
        return (ResourceKey<Registry<T>>) key;
    }

    // ---------------------------------------------------------------------------------------------
    // 播放阶段 payload
    // ---------------------------------------------------------------------------------------------

    @Override
    public <T extends CustomPacketPayload> void registerPlayPayload(CustomPacketPayload.Type<T> type,
                                                                   StreamCodec<? super RegistryFriendlyByteBuf, T> codec,
                                                                   PayloadDirection direction,
                                                                   PayloadHandler<T> handler) {
        if (this.payloadWindowClosed) {
            Constants.LOG.error("registerPlayPayload({}) 在 RegisterPayloadHandlersEvent 之后被调用，"
                    + "通道不会建立；有守卫的发送会一直返回 false（表现为联机静默无数据）", type.id());
            return;
        }
        this.pendingPayloads.add(registrar -> {
            switch (direction) {
                case S2C -> registrar.playToClient(type, codec, (payload, context) ->
                        handler.handle(payload, new NeoForgePayloadContext(context)));
                case C2S -> registrar.playToServer(type, codec, (payload, context) ->
                        handler.handle(payload, new NeoForgePayloadContext(context)));
            }
        });
    }

    @Override
    public boolean hasSendChannel(ServerPlayer player, Identifier channelId) {
        if (player == null) {
            return false;
        }
        // player.connection 是 ServerGamePacketListenerImpl，经 IServerCommonPacketListenerExtension
        // 继承了 ICommonPacketListener（javap 于 patched MC 确认该接口链）。
        return NetworkRegistry.hasChannel(player.connection, channelId);
    }

    @Override
    public boolean sendToPlayer(ServerPlayer player, CustomPacketPayload payload) {
        if (player == null || payload == null || !hasSendChannel(player, payload.type().id())) {
            return false;
        }
        PacketDistributor.sendToPlayer(player, payload);
        return true;
    }

    @Override
    public boolean sendToServer(CustomPacketPayload payload) {
        if (!isClient() || payload == null) {
            return false;
        }
        return ClientSend.sendToServer(payload);
    }

    // ---------------------------------------------------------------------------------------------
    // 命令
    // ---------------------------------------------------------------------------------------------

    @Override
    public void registerCommand(CommandRegistrar registrar) {
        this.commandRegistrars.add(registrar);
        CommandDispatcher<CommandSourceStack> dispatcher = this.capturedDispatcher;
        if (dispatcher != null) {
            // 窗口已过（例如运行中动态注册）：直接补挂到上一次捕获的分发器，不静默丢弃。
            registrar.register(dispatcher);
        }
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
        if (this.packFindersWindowClosed) {
            // F-2 fail-closed：晚到的请求不可能再被冲刷，直接记 FAILED，不让调用方拿到「已注册」的错觉。
            markBuiltinPackFailed(packPath, "AddPackFindersEvent 已触发完，请求被丢弃（期望包序 " + position + "）");
            Constants.LOG.error("registerBuiltinDatapack({}) 在 AddPackFindersEvent 之后被调用，数据包不会挂载",
                    packPath);
            return;
        }
        this.builtinPackMounts.put(packPath, BuiltinDatapackMount.PENDING);
        this.builtinPackDetails.remove(packPath);
        // D84 复核结论：本侧无需改动，且依据是本侧自己的 API 面，不是「对侧改了所以没事」。
        // 取证（neoforge-26.3.0.119-sources.jar 现读）：
        //   AddPackFindersEvent#addPackFinders 的 @param packSource 写明「Controls whether the datapack is
        //   enabled or disabled by default」，@param alwaysActive 写明「forced active always」，
        //   方法体把后者直接送进 new PackSelectionConfig(alwaysActive, packPosition, false)。
        //   而这里传的 PackSource.BUILT_IN 在 26.3 原版是 create(decorateWithSource(...), true)，
        //   第二参数即 shouldAddAutomatically()=true；MinecraftServer#configurePackRepository 对
        //   「未选中且 pack.getPackSource().shouldAddAutomatically()」的包自动加入 selected
        //   （并打 "Found new data pack {}, loading it automatically"）。
        // ⇒ required=false 在本侧已经是「默认启用 + 用户可关」，与 Fabric 改后的 DEFAULT_ENABLED 同档；
        //   required=true 经 alwaysActive 变强制常驻，与 ALWAYS_ENABLED 同档。两档都不必动。
        this.pendingBuiltinPacks.add(new PendingBuiltinPack(packPath, event ->
                event.addPackFinders(packPath, PackType.SERVER_DATA, title, PackSource.BUILT_IN, required, position)));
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
    // 内部：总线订阅与冲刷
    // ---------------------------------------------------------------------------------------------

    private void subscribeModBus() {
        this.modBus.addListener(this::onRegisterPayloadHandlers);
        this.modBus.addListener(this::onNewDatapackRegistry);
        this.modBus.addListener(this::onAddPackFinders);
        this.modBus.addListener((Consumer<ModConfigEvent.Loading>) event -> runConfigReloadListeners("loading"));
        this.modBus.addListener((Consumer<ModConfigEvent.Reloading>) event -> runConfigReloadListeners("reloading"));
    }

    private void subscribeGameBus() {
        this.gameBus.addListener((Consumer<ChunkEvent.Load>) event -> {
            LevelChunk chunk = event.getChunk();
            if (event.getLevel() instanceof ServerLevel level) {
                this.chunkLoadListeners.forEach(listener -> listener.onChunk(level, chunk));
            }
        });
        this.gameBus.addListener((Consumer<ChunkEvent.Unload>) event -> {
            LevelChunk chunk = event.getChunk();
            if (event.getLevel() instanceof ServerLevel level) {
                this.chunkUnloadListeners.forEach(listener -> listener.onChunk(level, chunk));
            }
        });
        this.gameBus.addListener((Consumer<LevelEvent.Unload>) event -> {
            LevelAccessor level = event.getLevel();
            if (level instanceof ServerLevel serverLevel) {
                this.levelUnloadListeners.forEach(listener -> listener.onLevelUnload(serverLevel));
            }
        });
        this.gameBus.addListener((Consumer<ServerStartedEvent>) event -> {
            this.serverStartedListeners.forEach(listener -> listener.onServer(event.getServer()));
            runConfigReloadListeners("server-started");
        });
        this.gameBus.addListener((Consumer<ServerStoppedEvent>) event ->
                this.serverStoppedListeners.forEach(listener -> listener.onServer(event.getServer())));
        this.gameBus.addListener((Consumer<RegisterCommandsEvent>) event -> {
            this.capturedDispatcher = event.getDispatcher();
            this.commandRegistrars.forEach(registrar -> registrar.register(event.getDispatcher()));
        });
        this.gameBus.addListener((Consumer<OnDatapackSyncEvent>) event -> {
            ServerPlayer player = event.getPlayer();
            MinecraftServer server = event.getPlayerList().getServer();
            this.datapackSyncListeners.forEach(listener -> listener.onSync(server, player));
            if (player == null) {
                runConfigReloadListeners("datapack-reload");
            }
        });
        this.gameBus.addListener((Consumer<TagsUpdatedEvent>) event -> {
            RegistryAccess registries = event.getRegistries();
            boolean clientSide = event instanceof TagsUpdatedEvent.ClientPacketReceived;
            this.tagsReloadListeners.forEach(listener -> listener.onTagsLoaded(registries, clientSide));
        });
    }

    private void onRegisterPayloadHandlers(RegisterPayloadHandlersEvent event) {
        // optional()：没装本模组的原版客户端也可以进服，只是收不到天气包。这是源线口径，不是本线新裁：
        // 源线 network/LocalizedrainNetwork.java 的 register(...) 里就是
        // event.registrar("14").optional()，那条注释写明「没装本模组的原版客户端也可以连，
        // 只是收不到天气包」。缺 .optional() 时 NeoForge 26.3 会把「对端缺少非可选 payload」
        // 判为协商失败（[nf] network/negotiation/NetworkComponentNegotiator 的 negotiate(...) 规则表：
        // 任一侧有非可选组件而对端缺失即失败；buildDisabledOptionalComponents 只降级 optional 的缺失项）。
        // 原版对端走 NetworkRegistry#initializeOtherConnection，该方法拿空通道表逐个协议协商，
        // 失败即回「Please install NeoForge …」并断开，于是 LrNetwork.canSend 的降级分支永远走不到。
        // 注意 optional() 只管「对端完全没有该通道」；两端都装了本模组时版本串仍按相等校验，
        // 所以它不放宽字段布局，三条版本标尺（网络 "1" / 天气存档 1 / 风暴存档 1）都不因本行变动（D3）。
        PayloadRegistrar registrar = event.registrar(LrNetworkProtocol.PLAY_PROTOCOL).optional();
        this.pendingPayloads.forEach(pending -> pending.accept(registrar));
        this.payloadWindowClosed = true;
        Constants.LOG.info("NeoForge payload 注册完成：{} 个通道，{}",
                this.pendingPayloads.size(), LrNetworkProtocol.describe(getPlatformName()));
    }

    private void onNewDatapackRegistry(NewDatapackRegistryEvent event) {
        this.pendingDatapackRegistries.forEach(pending -> pending.accept(event));
        this.datapackRegistryWindowClosed = true;
    }

    /**
     * 冲刷内置数据包请求（F-2 的 fail-closed 修复点）。
     *
     * <p>旧写法是 {@code this.pendingBuiltinPacks.forEach(pending -> pending.accept(event))} 后才置窗口标志：
     * 任何一个包抛异常，循环就中断 ⇒ 后面的包永远不再挂载，且 {@code packFindersWindowClosed} 停在 false，
     * 于是<b>之后</b>进来的注册请求会被排进一个再也不会被冲刷的队列——调用方看到「已注册」，运行期才在
     * 数据包仓库里炸掉，归因极难。现在逐包 try/catch：失败只影响自己、原因进台账与日志、
     * 窗口标志照常置位。语义与 Fabric 侧 {@code FabricPlatformHelper.registerBuiltinDatapack}
     * 的「返回 false 即 FAILED 并记原因」一致（两侧都做到：不返回未验证的成功、可归因、不静默）。
     */
    private void onAddPackFinders(AddPackFindersEvent event) {
        if (event.getPackType() != PackType.SERVER_DATA) {
            // 本模组的内置包只挂 SERVER_DATA（预设是数据包，不是资源包）。非目标类型不动队列、不置窗口标志。
            return;
        }
        int mounted = 0;
        int failed = 0;
        for (PendingBuiltinPack pending : this.pendingBuiltinPacks) {
            try {
                pending.action().accept(event);
                this.builtinPackMounts.put(pending.packPath(), BuiltinDatapackMount.MOUNTED);
                this.builtinPackDetails.remove(pending.packPath());
                mounted++;
            } catch (Throwable failure) {
                failed++;
                markBuiltinPackFailed(pending.packPath(), "addPackFinders 抛出 "
                        + failure.getClass().getName() + ": " + failure.getMessage());
                Constants.LOG.error("内置数据包 {} 挂载失败，模组将按「预设缺失」降级运行（F-2 fail-closed）",
                        pending.packPath(), failure);
            }
        }
        this.packFindersWindowClosed = true;
        if (failed > 0) {
            Constants.LOG.error("内置数据包冲刷完成：成功 {} 个、失败 {} 个；失败清单见上一段堆栈", mounted, failed);
        }
    }

    /** 排队条目：把包路径与挂载动作绑在一起，失败才能归因到具体包。 */
    private record PendingBuiltinPack(Identifier packPath, Consumer<AddPackFindersEvent> action) {
    }

    private void runConfigReloadListeners(String reason) {
        if (this.configReloadListeners.isEmpty()) {
            return;
        }
        Constants.LOG.debug("配置重载信号（{}）分发给 {} 个监听器", reason, this.configReloadListeners.size());
        this.configReloadListeners.forEach(Runnable::run);
    }

    // ---------------------------------------------------------------------------------------------
    // 渲染后端读取器（G2-P3 从 common 迁入，只在客户端加载）
    // ---------------------------------------------------------------------------------------------

    /**
     * 把后端读取体注册进 common 的调度器。只在 {@link #isClient()} 为真时执行，因此专用服务端上
     * 本构造器不会解析 {@code ClientRenderBackendReader}，也就不会解析它引用的 blaze3d / renderpearl /
     * client 类——这批类在 26.3 的专用服务端 jar 里整体缺失（取证见
     * {@code common/.../platform/render/RenderBackendReader} 的类注释）。
     *
     * <p>NeoForge 两侧共用一个 MC jar，所以「类存在」不是判据、{@code Dist} 才是；这正是本线坚持用
     * {@code FMLEnvironment.getDist().isClient()} 而不是 {@code Class.forName} 猜环境的原因（STR-02③）。
     */
    private void registerRenderBackendReader() {
        if (isClient()) {
            RenderBackendProbe.registerReader(new ClientRenderBackendReader());
        }
    }

    /**
     * NeoForge 侧的渲染后端读取实现，与 {@code FabricPlatformHelper.ClientRenderBackendReader}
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

    /** {@code IPayloadContext} 的中立包装：只搬 {@code player()} 与「切主线程」两件事。 */
    private static final class NeoForgePayloadContext implements PlayPayloadContext {
        private final IPayloadContext context;

        NeoForgePayloadContext(IPayloadContext context) {
            this.context = context;
        }

        @Override
        public Player player() {
            return this.context.player();
        }

        @Override
        public void executeOnMainThread(Runnable task) {
            this.context.enqueueWork(task);
        }
    }

    /** 只被客户端路径引用，避免专用服务端在校验本类时把 {@code net.minecraft.client.*} 拉进来。 */
    private static final class ClientSend {        static boolean sendToServer(CustomPacketPayload payload) {
            net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
            if (client == null || client.getConnection() == null) {
                return false;
            }
            // ClientPacketListener 经 IClientCommonPacketListenerExtension 提供 send(CustomPacketPayload)
            // （javap 于 minecraft-patched-26.3.0.119-merged.jar 确认接口链）。
            client.getConnection().send(payload);
            return true;
        }
    }
}
