package com.spectrum255.localizedrain.datapack;

import com.spectrum255.localizedrain.Constants;
import com.spectrum255.localizedrain.api.DimensionWindProfile;
import com.spectrum255.localizedrain.api.DimensionWindProfiles;
import com.spectrum255.localizedrain.api.WeatherType;
import com.spectrum255.localizedrain.api.WeatherTypes;
import com.spectrum255.localizedrain.platform.Services;
import com.spectrum255.localizedrain.platform.debug.WeatherDebugReport;
import com.spectrum255.localizedrain.platform.services.DatapackRegistryLayer;
import com.spectrum255.localizedrain.platform.services.IPlatformHelper.BuiltinDatapackMount;
import com.spectrum255.localizedrain.weather.BuiltinPresetDatapack;
import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;

/**
 * 数据包注册表的<b>声明</b>与<b>消费</b>接线点（G2-S3）。
 *
 * <p>本类关掉的是三个「有定义、无调用者」的断口（台账 L-R2-8）：
 * {@code IPlatformHelper#registerDatapackRegistry}、{@code WeatherTypes#setLocalRegistryMirror}、
 * {@code WeatherTypes#definitionDigest}。声明侧与生命周期侧的语义都按源线迁移：注册段对应
 * {@code SRC/Localizedrain.java} 构造期那个 {@code DataPackRegistryEvent.NewRegistry} 监听器
 * （体内逐条 {@code event.dataPackRegistry(KEY, CODEC, CODEC)}），生命周期段对应同文件里那几个
 * {@code NeoForge.EVENT_BUS.addListener(...)}（启动／停止／标签／数据包同步），
 * 只是把 NeoForge 专有事件换成 {@link Services#PLATFORM} 上的中立订阅方法，因此 Fabric 与 NeoForge
 * 走的是同一份 common 代码，不需要各写一套。</p>
 *
 * <p><b>为什么必须放在 mod 构造期</b>：NeoForge 26.3 的 {@code NewDatapackRegistryEvent} 只在 mod 构造期
 * 由 {@code RegistryManager.postNewRegistryEvent} 发一次，{@code NeoForgePlatformHelper} 之后把窗口关掉并
 * 只打 error；Fabric 的 {@code DynamicRegistries.register} 是立即改写注册表集合，晚调用不会影响本次加载
 * （{@code DynamicRegistrySetupCallback} 触发得更晚，救不回来）。两侧的共同下界因此都是「mod 入口初始化」。</p>
 *
 * <p><b>层选择（主管裁决 C-44）</b>：两个表都取 {@link DatapackRegistryLayer#WORLD}，
 * {@code networkCodec} 直接传条目 codec 本身，逐字段对齐源线的
 * {@code dataPackRegistry(KEY, CODEC, CODEC)}。不选 RELOADABLE 的原因是本线取证已确认
 * RELOADABLE 对 {@code server.registryAccess()} 与握手同步都<b>不可见</b>，而源线只有一个
 * 「数据包注册表（世界加载层）」概念——选 WORLD 才是回归等价，选 RELOADABLE 会改变行为。
 * 注意 {@code DatapackRegistryLayer} 的注释仍写着「天气类型/风暴档案建议 RELOADABLE」，
 * 那是 C-44 之前的口径，与本类实现不一致，已进差异台账（该文件归平台构建席，本席不改）。</p>
 *
 * <p><b>本片刻意没登记的表</b>：{@code storm_profile} 与 {@code biome_climate}。理由是持有类缺席
 * （{@code StormProfiles} 被主管明确排除出本片；{@code BiomeClimates} 本线未移植），而
 * {@code ResourceKey} 只能有一个声明处——在接线类里为同一个 id 再建一份 key，会在
 * {@code LayeredRegistryAccess#collectRegistries} 撞出「Duplicated registry」。
 * 详见交付文档的待接点表。</p>
 */
public final class DatapackRegistryWiring {

    /**
     * 重连提示的翻译键。与源线逐字一致（{@code SRC/Localizedrain.java} 的
     * {@code OnDatapackSyncEvent} 监听器里那句 {@code Component.translatable("message.localizedrain.definitions_changed")}）。
     *
     * <p>本线目前没有 {@code assets/<ns>/lang/*.json}，所以这句在实机上会先显示成键名；
     * 键值归语言/资源片补，本类不自创第二条文案。</p>
     */
    public static final String MESSAGE_DEFINITIONS_CHANGED = "message.localizedrain.definitions_changed";

    /**
     * 空投影探针的阶段名之一：服务端启动完成。既是日志里的字面串，也是
     * {@link #WARNED_EMPTY_PROJECTION_STAGES} 的键——单一定义源，门禁判据直接引用本常量而不是抄字面串。
     */
    public static final String STAGE_SERVER_STARTED = "服务端启动";

    /** 空投影探针的阶段名之二：全局数据包同步（{@code /reload} 那一条分支）。同 {@link #STAGE_SERVER_STARTED}。 */
    public static final String STAGE_DATAPACK_SYNC = "数据包同步";

    /**
     * 上一次「全局数据包重载」看到的天气类型定义指纹。0 表示尚未取样。
     *
     * <p>非零判定（{@code != 0L}）与源线 {@code :184} 一致：第一次全局同步只记基线、不打扰玩家，
     * 避免刚进存档就全员弹「请重连」。</p>
     */
    private static long lastDefinitionDigest;

    /** 缺表告警按键只打一次；{@link #onServerStopped} 清空，保证换存档后仍能重新提示。 */
    private static final Set<ResourceKey<?>> WARNED_MISSING_REGISTRIES = ConcurrentHashMap.newKeySet();

    /**
     * 空投影告警按阶段只打一次（{@code 服务端启动} 与 {@code 数据包同步} 各一枚），
     * {@link #onServerStopped} 清空。与 {@link #WARNED_MISSING_REGISTRIES} 分开是因为两者判据不同态：
     * 那里是「表查不到」，这里是「表在而零条目」。
     */
    private static final Set<String> WARNED_EMPTY_PROJECTION_STAGES = ConcurrentHashMap.newKeySet();

    private static boolean registered;

    private DatapackRegistryWiring() {
    }

    /**
     * 登记本片已就绪的数据包注册表，并挂上消费它们的四个生命周期监听。
     * <b>只能在 mod 构造／初始化阶段调用</b>，且只需调用一次。
     *
     * @return {@code true} 表示本次调用完成了登记；{@code false} 表示重复调用（已忽略）
     */
    public static boolean register() {
        if (registered) {
            Constants.LOG.error("数据包注册表接线已登记过一次，忽略重复调用（重复登记会让 Fabric 直接抛 "
                    + "IllegalArgumentException）");
            return false;
        }
        registered = true;

        // —— 声明层（对齐源线 SRC/Localizedrain.java 构造期 NewRegistry 监听器里的
        //     dataPackRegistry(WeatherTypes...) 与 dataPackRegistry(DimensionWindProfiles...) 两条声明）——
        // networkCodec 传同一个 codec：源线 dataPackRegistry(KEY, CODEC, CODEC) 就是这个含义（C-44）。
        Services.PLATFORM.registerDatapackRegistry(
                WeatherTypes.REGISTRY_KEY, WeatherType.CODEC, WeatherType.CODEC, DatapackRegistryLayer.WORLD);
        Services.PLATFORM.registerDatapackRegistry(
                DimensionWindProfiles.REGISTRY_KEY,
                DimensionWindProfile.CODEC, DimensionWindProfile.CODEC, DatapackRegistryLayer.WORLD);

        // —— 消费层：四个生命周期点，与源线 :107 / :139 / :152 / :159 一一对应 ——
        Services.PLATFORM.onServerStarted(DatapackRegistryWiring::onServerStarted);
        Services.PLATFORM.onServerStopped(DatapackRegistryWiring::onServerStopped);
        Services.PLATFORM.onTagsReload(DatapackRegistryWiring::onTagsReload);
        Services.PLATFORM.onDatapackSync(DatapackRegistryWiring::onDatapackSync);

        Constants.LOG.info("已登记数据包注册表 {} 与 {}（层=WORLD，networkCodec=elementCodec）",
                WeatherTypes.REGISTRY_KEY.identifier(), DimensionWindProfiles.REGISTRY_KEY.identifier());
        return true;
    }

    /**
     * 服务端启动完成：标签已绑定、注册表已装载，此时清一次解析缓存并记下定义指纹基线。
     *
     * <p>源线同一位置还做了 {@code invalidateWeatherCaches()} 的全套（风暴/风场/兼容查询等），
     * 那些持有类尚未移植，本类只做 {@code weather_type} 自己负责的那一条（源线集合内的
     * {@code WeatherTypes.invalidate()}，出处是 {@code SRC/Localizedrain.java} 的
     * {@code invalidateWeatherCaches()}）。</p>
     */
    private static void onServerStarted(MinecraftServer server) {
        WeatherTypes.invalidate();
        lastDefinitionDigest = WeatherTypes.definitionDigest(server.overworld());
        // 「条目数」与指纹同行打印（D94 允许的同进程口径）：指纹是散列，看不出「空表」与「表缺席」，
        // 而这两者的处置完全不同。字面串「定义指纹基线」保持连续，实机清单的针不受影响。
        Constants.LOG.info("[localizedrain] weather_type 定义指纹基线 = {}（条目数={}；-1=表查不到 0=表在而零条目）",
                Long.toHexString(lastDefinitionDigest), WeatherTypes.definitionCount(server.overworld()));
        probeEmptyDefinitionProjection(server, lastDefinitionDigest, STAGE_SERVER_STARTED);
        // devDebug 摘要（G3-8F 件①）：与上面两行同帧、同线程，关闭时该方法首行即返回，不产生任何额外读数。
        WeatherDebugReport.logServerStage(STAGE_SERVER_STARTED, server);
    }

    /**
     * 服务端停止／换存档：镜像与指纹都是进程级静态，必须复位，否则下一个存档会读到上一个世界的定义。
     * 对齐源线 {@code SRC/Localizedrain.java} 构造期 {@code ServerStoppedEvent} 监听器里的
     * 镜像与指纹复位段（{@code WeatherTypes.clearLocalRegistryMirror()} 等）。
     */
    private static void onServerStopped(MinecraftServer server) {
        WeatherTypes.clearLocalRegistryMirror();
        DimensionWindProfiles.clearLocalRegistryMirror();
        lastDefinitionDigest = 0L;
        WARNED_MISSING_REGISTRIES.clear();
        WARNED_EMPTY_PROJECTION_STAGES.clear();
    }

    /**
     * 标签重载：清天气类型解析缓存。对齐源线 {@code SRC/Localizedrain.java} 的
     * {@code TagsUpdatedEvent} 监听器分支——那里同样不区分服务端/客户端，因为缓存是双侧共享的静态表。
     *
     * <p>注意这只清缓存，<b>不换镜像</b>：WORLD 层注册表的条目在 {@code /reload} 后是重建的，
     * 镜像的刷新统一走 {@link #onDatapackSync}，避免两处各自持有不同版本的 {@code Registry} 引用。</p>
     */
    private static void onTagsReload(RegistryAccess registries, boolean clientSide) {
        WeatherTypes.invalidate();
    }

    /**
     * 数据包内容同步完成。
     *
     * <p><b>{@code player == null} 这条分支必须单独保留</b>（源线 {@code SRC/Localizedrain.java} 的
     * {@code OnDatapackSyncEvent} 监听器入口就是 {@code if (event.getPlayer() == null)} 这个判空）：
     * NeoForge 的 {@code OnDatapackSyncEvent} 在 {@code /reload} 时 player 为 null，玩家进服也会触发一次；
     * 只有前者代表「定义可能换了」，后者只该按现有定义继续发。逐玩家分支直接返回，不做任何重建。</p>
     */
    private static void onDatapackSync(MinecraftServer server, ServerPlayer player) {
        if (player != null) {
            return;
        }
        WeatherTypes.invalidate();

        Registry<WeatherType> weatherRegistry = lookup(server, WeatherTypes.REGISTRY_KEY);
        Registry<DimensionWindProfile> windRegistry = lookup(server, DimensionWindProfiles.REGISTRY_KEY);
        // 源线在这里传 .orElse(null)，即「查不到就清掉镜像」而不是保留旧的：本类保持一致。
        WeatherTypes.setLocalRegistryMirror(weatherRegistry);
        DimensionWindProfiles.setLocalRegistryMirror(windRegistry);
        warnMissingRegistry(weatherRegistry, WeatherTypes.REGISTRY_KEY,
                "天气类型会全部回落到内置四条定义，预设包里的条目不会被读到");
        warnMissingRegistry(windRegistry, DimensionWindProfiles.REGISTRY_KEY,
                "维度风档案查不到任何条目（该表目前只登记未消费，消费点在风场解析片）");

        // 注册表在登录阶段同步，已在线客户端拿不到新定义：检测到变化时明确提示重连
        // （源线 SRC/Localizedrain.java 的 OnDatapackSyncEvent 监听器尾部那段 digest 比对）。
        long digest = WeatherTypes.definitionDigest(server.overworld());
        probeEmptyDefinitionProjection(server, digest, STAGE_DATAPACK_SYNC);
        if (lastDefinitionDigest != 0L && digest != lastDefinitionDigest) {
            notifyDefinitionsChanged(server, digest);
        }
        lastDefinitionDigest = digest;
        // devDebug 摘要（G3-8F 件①）：放在指纹基线更新之后，读到的必然是本帧刷新过的镜像，
        // 与上面判据行、变化通知行同源；关闭时该方法首行即返回。
        WeatherDebugReport.logServerStage(STAGE_DATAPACK_SYNC, server);
    }

    /**
     * 取服务端注册表访问里的某个动态注册表；查不到就返回 {@code null}，由调用方按「无定义」处理。
     *
     * <p>26.3 里 1.21 的 {@code RegistryAccess#registry(Key)} 已改成 {@code lookup(Key)} 并返回
     * {@code Optional<Registry<E>>}（取证 {@code net/minecraft/core/RegistryAccess.java} 中该接口方法的
     * 声明签名，视图 [mc] 与 [vp] 一致），
     * 这是源线 {@code SRC/Localizedrain.java} 的 {@code OnDatapackSyncEvent} 监听器里
     * {@code registryAccess().registry(...).orElse(null)} 那两行的直接对应物。
     * {@code MinecraftServer#registryAccess()} 返回的是 {@code this.registries.compositeAccess()}
     * （取证视图 [vp] 里该方法的方法体首行）——它只看得到
     * 静态层与 WORLD／DIMENSIONS 层，看不到 RELOADABLE，这正是本片两个表选 WORLD 的运行期依据。</p>
     */
    private static <T> Registry<T> lookup(MinecraftServer server, ResourceKey<Registry<T>> key) {
        return server.registryAccess().lookup(key).orElse(null);
    }

    /**
     * 表整体缺席时打一次 WARN（按注册表键区分，两个表互不吞告警）。
     * 复位点在 {@code onServerStopped}，保证换存档后仍能重新提示。
     *
     * <p>这不是源线行为，是本线新增的可观测性：注册表没登记成功（错过 mod 构造期窗口）与数据包本身为空，
     * 在运行期表现为同一个「按 id 查不到条目」，必须能一眼区分，否则排查会指向错的方向。</p>
     */
    private static void warnMissingRegistry(Registry<?> registry, ResourceKey<?> key, String consequence) {
        if (registry != null || !WARNED_MISSING_REGISTRIES.add(key)) {
            return;
        }
        Constants.LOG.warn("[localizedrain] 注册表 {} 在本次数据包同步里查不到：{}。"
                + "若这是首次出现，请检查 mod 构造期是否调用了 DatapackRegistryWiring.register()",
                key.identifier(), consequence);
    }

    /**
     * RG-01 可见化（B 案）：投影「表在而零条目」且内置预设包确认已挂载时，当场打一条
     * <b>默认日志档（{@code latest.log}）就可见</b>的 WARN，把本世界的数据包选择态现读出来。
     *
     * <p><b>为什么判据是这两件事的合取</b>：
     * {@code digest == }{@link WeatherTypes#EMPTY_DEFINITION_DIGEST} 只说明「WORLD 层 {@code weather_type}
     * 投影是空集」；{@code mount == }{@link BuiltinDatapackMount#MOUNTED} 才说明「预设包确实交给了加载器」。
     * 两者同时成立，剩下的唯一解释就是「包进了仓库、却没进本世界的选择态」——RG-01 的实测形态正是这一种
     * （id 被记在世界存档持久化的禁用名单里）。表整体缺席走 {@link #warnMissingRegistry}，挂载失败走
     * {@code IPlatformHelper} 自己的 error 分支，三条各报各的态，不会互相吞，也不需要新开关来藏差异。</p>
     *
     * <p><b>包 id 两侧不同形，所以按后缀现读而不是拼字面量</b>：Fabric 形如
     * {@code localizedrain:builtin_datapacks/weather_presets}，NeoForge 在外面再套一层 {@code mod/} 前缀。
     * 日志里打印的是从 {@link PackRepository} 现读到的真实 id，也就是 {@code /datapack enable <id>}
     * 能直接粘用的那一枚；零命中时明写「仓库里没有任何匹配 id」，按本线 C-99 口径把「没扫」与「扫了没中」
     * 分开。</p>
     *
     * <p><b>为什么写「需重启」而不是「/reload 即可」</b>：26.3 的 {@code ReloadableServerRegistries#reload}
     * 只带 RELOADABLE 层，{@code MinecraftServer#reloadResources} 复用 WorldStem 已有的注册表访问，
     * 而本片两张表都登记在 WORLD 层（C-44）——改完选择态不重启，本投影不会变。这句话是给排查者的
     * 硬结论，不是保守措辞。</p>
     *
     * @param stage 阶段名（{@link #STAGE_SERVER_STARTED}／{@link #STAGE_DATAPACK_SYNC}），同时是去重键
     */
    private static void probeEmptyDefinitionProjection(MinecraftServer server, long digest, String stage) {
        if (digest != WeatherTypes.EMPTY_DEFINITION_DIGEST) {
            return;
        }
        if (Services.PLATFORM.getBuiltinDatapackMount(BuiltinPresetDatapack.PACK_ID) != BuiltinDatapackMount.MOUNTED) {
            return;
        }
        if (!WARNED_EMPTY_PROJECTION_STAGES.add(stage)) {
            return;
        }
        Constants.LOG.warn("[localizedrain] {}：weather_type 投影为空（定义指纹 = 空集初值 {}），"
                        + "但内置预设包已确认挂载——包里的条目没有进入本世界的 WORLD 层注册表，"
                        + "天气类型会静默回落到内置定义。数据包选择态现读：{}。"
                        + "若上面那枚 id 不在选中集，用 /datapack enable <id> 打开后必须重启服务端："
                        + "本线的 weather_type 与 dimension_wind_profile 都登记在 WORLD 层，"
                        + "/reload 不重刷 WORLD 层，只改选择态不重启不会生效。",
                stage, Long.toHexString(digest), describePresetPackSelection(server));
    }

    /**
     * 现读数据包仓库里与内置预设同后缀的全部条目，输出「真实 id／是否在选中集／兼容性／是否必选」，
     * 并先给仓库规模（available／selected 总枚数）。
     *
     * <p>{@code 兼容性} 用 {@link Pack#getCompatibility()}：预设包的 {@code pack_format} 与本版本
     * {@code PackFormat} 不同代时会显示成 {@code TOO_OLD} 一类，那是「包被挂上但被兼容性判断拦下」的
     * 另一条独立线索，必须在同一条日志里看得见，否则排查者只能再开一窗。</p>
     */
    private static String describePresetPackSelection(MinecraftServer server) {
        PackRepository repository = server.getPackRepository();
        String suffix = BuiltinPresetDatapack.PACK_ID.toString();
        Collection<String> available = repository.getAvailableIds();
        Collection<String> selected = repository.getSelectedIds();
        StringBuilder out = new StringBuilder(160);
        out.append("仓库规模 available=").append(available.size())
                .append("枚 selected=").append(selected.size()).append("枚；");
        int hits = 0;
        for (String id : available) {
            if (id == null || !id.endsWith(suffix)) {
                continue;
            }
            hits++;
            Pack pack = repository.getPack(id);
            out.append("[id=").append(id)
                    .append(" 选中=").append(selected.contains(id))
                    .append(" 兼容=").append(pack == null ? "未知(仓库取不到Pack)" : pack.getCompatibility())
                    .append(" 必选=").append(pack != null && pack.isRequired())
                    .append("]");
        }
        if (hits == 0) {
            out.append("[仓库里没有任何 id 以 ").append(suffix).append(" 结尾——内置预设包没进本世界的包仓库]");
        }
        return out.toString();
    }

    /** 向全部在线玩家发重连提示，并在日志里留一条同义记录（本线尚无 lang 文件，见 {@link #MESSAGE_DEFINITIONS_CHANGED}）。 */
    private static void notifyDefinitionsChanged(MinecraftServer server, long digest) {
        PlayerList playerList = server.getPlayerList();
        if (playerList == null) {
            return;
        }
        for (ServerPlayer online : playerList.getPlayers()) {
            online.sendSystemMessage(Component.translatable(MESSAGE_DEFINITIONS_CHANGED));
        }
        Constants.LOG.warn("[localizedrain] weather_type definitions changed after datapack reload "
                + "(digest {} -> {}); {} online client(s) need to reconnect",
                Long.toHexString(lastDefinitionDigest), Long.toHexString(digest), playerList.getPlayerCount());
    }

    /** 诊断读数：当前记下的定义指纹（0 = 未取样）。供测试与排障使用。 */
    public static long lastDefinitionDigest() {
        return lastDefinitionDigest;
    }

    /** 诊断读数：本片是否已完成登记。 */
    public static boolean isRegistered() {
        return registered;
    }
}
