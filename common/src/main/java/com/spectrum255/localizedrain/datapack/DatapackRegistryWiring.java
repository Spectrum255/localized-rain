package com.spectrum255.localizedrain.datapack;

import com.spectrum255.localizedrain.Constants;
import com.spectrum255.localizedrain.api.DimensionWindProfile;
import com.spectrum255.localizedrain.api.DimensionWindProfiles;
import com.spectrum255.localizedrain.api.WeatherType;
import com.spectrum255.localizedrain.api.WeatherTypes;
import com.spectrum255.localizedrain.platform.Services;
import com.spectrum255.localizedrain.platform.services.DatapackRegistryLayer;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;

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
     * 上一次「全局数据包重载」看到的天气类型定义指纹。0 表示尚未取样。
     *
     * <p>非零判定（{@code != 0L}）与源线 {@code :184} 一致：第一次全局同步只记基线、不打扰玩家，
     * 避免刚进存档就全员弹「请重连」。</p>
     */
    private static long lastDefinitionDigest;

    /** 缺表告警按键只打一次；{@link #onServerStopped} 清空，保证换存档后仍能重新提示。 */
    private static final Set<ResourceKey<?>> WARNED_MISSING_REGISTRIES = ConcurrentHashMap.newKeySet();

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
        Constants.LOG.info("[localizedrain] weather_type 定义指纹基线 = {}", Long.toHexString(lastDefinitionDigest));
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
        if (lastDefinitionDigest != 0L && digest != lastDefinitionDigest) {
            notifyDefinitionsChanged(server, digest);
        }
        lastDefinitionDigest = digest;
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
