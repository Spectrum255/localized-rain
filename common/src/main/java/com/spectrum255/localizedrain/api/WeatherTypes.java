package com.spectrum255.localizedrain.api;

import com.spectrum255.localizedrain.Constants;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

/**
 * 天气类型注册表（数据包注册表）。
 *
 * <p>注册表键是 {@code localizedrain:weather_type}；内置三个类型：
 * {@code clear}、{@code rain}、{@code thunder}。数据包可以在
 * {@code data/<namespace>/localizedrain/weather_type/<id>.json} 里新增类型，
 * 再用黑白名单/强制天气/风暴阶段或 {@link WeatherApi#setWeather} 使用。</p>
 */
public final class WeatherTypes {
    public static final ResourceKey<Registry<WeatherType>> REGISTRY_KEY =
            ResourceKey.createRegistryKey(Identifier.fromNamespaceAndPath(Constants.MOD_ID, "weather_type"));

    public static final Identifier CLEAR_ID = id("clear");
    public static final Identifier RAIN_ID = id("rain");
    public static final Identifier THUNDER_ID = id("thunder");

    /** 注册表缺失某个内置类型时的兜底实例（例如数据包删掉了内置 JSON）。 */
    public static final WeatherType CLEAR_TYPE =
            new WeatherType("weather.localizedrain.clear", false, Biome.Precipitation.NONE, false);
    public static final WeatherType RAIN_TYPE =
            new WeatherType("weather.localizedrain.rain", true, Biome.Precipitation.RAIN, false);
    public static final WeatherType THUNDER_TYPE =
            new WeatherType("weather.localizedrain.thunder", true, Biome.Precipitation.RAIN, true);

    /**
     * 天气类型标签：默认自然天气池。
     *
     * <p>本模组不内置任何标签文件；数据包可以在
     * {@code data/<namespace>/tags/localizedrain/weather_type/natural.json} 里定义它。
     * 标签不存在时回退到内置的 {@code clear}/{@code rain}/{@code thunder}，所以默认行为不变；
     * 标签一旦存在就以标签内容为准（可以是空列表，表示默认不再自然变天）。</p>
     */
    public static final TagKey<WeatherType> NATURAL =
            TagKey.create(REGISTRY_KEY, Identifier.fromNamespaceAndPath(Constants.MOD_ID, "natural"));

    /** 按 id 缓存解析结果；注册表随数据包重载变化，配置重载/服务器启动时清空。 */
    private static final Map<Identifier, WeatherType> CACHE = new ConcurrentHashMap<>();
    private static volatile Registry<WeatherType> localRegistryMirror;

    /** 内置晴天被数据包改写时只提示一次（每次 {@link #invalidate()} 后重新提示）。 */
    private static final Set<Identifier> WARNED_BUILTIN = ConcurrentHashMap.newKeySet();

    /** 天气类型自相矛盾（写了 precipitation 但 has_precipitation=false）每次重载只提示一次。 */
    private static final Set<Identifier> WARNED_INCONSISTENT = ConcurrentHashMap.newKeySet();

    private WeatherTypes() {}

    private static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(Constants.MOD_ID, path);
    }

    /**
     * 按 id 取天气类型。未知 id（例如附属模组被移除、旧存档）回退到晴天；
     * 只读，不创建任何状态。
     */
    public static WeatherType byId(Level level, Identifier typeId) {
        WeatherType resolved = resolve(level, typeId);
        return resolved == null ? CLEAR_TYPE : resolved;
    }

    /**
     * 按 id 取天气类型；未注册时返回 {@code null}（不回落晴天）。
     * 只读，不创建任何状态。客户端也可用（数据包注册表会在登录时同步）。
     */
    public static WeatherType resolve(Level level, Identifier typeId) {
        if (typeId == null) {
            return null;
        }
        WeatherType cached = CACHE.get(typeId);
        if (cached != null) {
            return cached;
        }
        Registry<WeatherType> registry = registry(level);
        WeatherType resolved = registry == null ? null : registry.getOptional(typeId).orElse(null);
        if (resolved != null) {
            resolved = resolved.withDerivedDisplayKey(typeId);
            resolved = normalizeBuiltin(typeId, resolved);
            CACHE.put(typeId, resolved);
        }
        return resolved;
    }

    /**
     * 规范化内置类型：{@code clear} 的定义不允许被数据包改成会降水/雷暴。
     *
     * <p>晴天判定完全依赖 {@code CLEAR_ID} 的 id 相等（过滤器、HUD、自然池），如果 clear 同时
     * 具备降水/雷暴能力，会出现「过滤器认为晴天、状态却在降水」的互斥状态。数据包改写时这里
     * 强制压回晴天能力位，只保留显示名与渲染提示，并提示一次。</p>
     */
    private static WeatherType normalizeBuiltin(Identifier typeId, WeatherType type) {
        if (type.precipitation() != Biome.Precipitation.NONE && !type.hasPrecipitation()
                && WARNED_INCONSISTENT.add(typeId)) {
            Constants.LOG.warn(
                    "Weather type '{}' sets precipitation={} but has_precipitation=false; the capability flag wins",
                    typeId, type.precipitation());
        }
        if (CLEAR_ID.equals(typeId) && (type.hasPrecipitation() || type.allowsThunder())) {
            if (WARNED_BUILTIN.add(typeId)) {
                Constants.LOG.warn(
                        "Built-in weather type '{}' was overridden with precipitation/thunder; forcing it back to clear",
                        typeId);
            }
            return new WeatherType(type.displayKey(), type.display(),
                    false, Biome.Precipitation.NONE, false,
                    type.particle(), type.sound(), type.particleCount(), type.soundIntervalTicks(),
                    type.visuals(), type.effects(), type.extra(), type.requiresSkylight(), type.skylight(),
                    type.lifecycle(), type.next());
        }
        return type;
    }

    /** 注册表里的全部天气类型 id，按注册顺序（数据包合并后）。 */
    public static List<Identifier> ids(Level level) {
        Registry<WeatherType> registry = registry(level);
        return registry == null ? List.of() : List.copyOf(registry.keySet());
    }

    /** 是否为内置的三个类型（内置类型走原版雨/雷通道，HUD 用原版天气行）。 */
    public static boolean isBuiltin(Identifier typeId) {
        return CLEAR_ID.equals(typeId) || RAIN_ID.equals(typeId) || THUNDER_ID.equals(typeId);
    }

    /** 1.7.0 起随模组附带、默认不参与自然生成的新增预设类型。 */
    private static final Set<Identifier> PRESET_IDS = Set.of(
            id("snow"), id("blizzard"), id("sandstorm"), id("fog"), id("overcast"),
            id("ashstorm"), id("soulmist"), id("voidstorm"), id("voidhaze"));

    /** 是否为内置新增天气预设（默认关闭，由 {@code enableBuiltinPresets} 控制是否进入自然池）。 */
    public static boolean isPreset(Identifier typeId) {
        return PRESET_IDS.contains(typeId);
    }

    /**
     * 默认自然天气池：优先使用 {@link #NATURAL} 标签；标签不存在时回退到内置的晴/雨/雷。
     * 标签存在但为空，表示默认不再自然变天。
     */
    public static List<Identifier> naturalIds(Level level) {
        Registry<WeatherType> registry = registry(level);
        if (registry != null) {
            Optional<HolderSet.Named<WeatherType>> tag = registry.get(NATURAL);
            if (tag.isPresent()) {
                return collect(tag.get());
            }
        }
        return List.of(CLEAR_ID, RAIN_ID, THUNDER_ID);
    }

    /** 解析天气类型标签；标签未定义时返回空列表。 */
    public static List<Identifier> tagIds(Level level, Identifier tagId) {
        Registry<WeatherType> registry = registry(level);
        if (registry == null) {
            return List.of();
        }
        Optional<HolderSet.Named<WeatherType>> tag = registry.get(TagKey.create(REGISTRY_KEY, tagId));
        return tag.map(WeatherTypes::collect).orElse(List.of());
    }

    /**
     * 当前注册表里全部天气类型的内容指纹（<b>id + 规范化内容投影</b>，按 id 排序后混入）。
     *
     * <p>用途：{@code /reload} 后比较数据包定义是否真的变了。{@code localizedrain:weather_type} 是
     * 登录/配置阶段同步的数据包注册表，服务端重载不会重新同步给已在线客户端；本模组只能在检测到变化时
     * 提示玩家重连，而不是假装新定义已经生效。</p>
     *
     * <p><b>混入基口径（D85）</b>：每条是 {@code id + "=" + type}，即 {@code WeatherType} 的 record
     * {@code toString} 全文，而<b>不是</b> {@code type.hashCode()}。原因是 record 自动 {@code hashCode}
     * 会逐分量递归，而本记录含枚举分量（{@code Biome.Precipitation}、{@code SkylightMode}、
     * {@code WeatherType.Effects.AttributeMod.Operation}），{@code Enum.hashCode()} 委托
     * {@code System.identityHashCode} ⇒ 旧口径的取值依赖进程历史，Fabric 与 NeoForge 两侧、
     * 乃至同侧两次冷启动都可能得到不同指纹，任何「跨端相等／跨进程可复现」的判据都不成立。
     * {@code toString} 一侧全部成员都是内容型：record 打印简名与逐分量值、枚举打 {@code name()}、
     * {@code Identifier} 打 {@code namespace:path}、{@code CompoundTag} 经 {@code StringTagVisitor}
     * 打按键排序的 SNBT（26.3 无长度截断），因此同一批定义在任意 JVM、任意加载器上得到同一枚值，
     * 客户端与服务端也可以直接互比。</p>
     *
     * <p>回归边界由 {@code RegistryViewGatesTest} 两枚用例守住：手抄投影常量锚（跨进程恒等）与
     * 身份哈希扰动守卫（禁止把按对象身份哈希的成分重新塞回混入基）。改动本方法的输入形式前必须同步改那两枚。</p>
     */
    /**
     * FNV-1a/64 的偏移初值，同时是「注册表存在但条目集为空」时 {@link #definitionDigest(Level)} 的返回值
     * ——空集不做任何混入，循环体一次都不执行，直接把初值当结果。
     *
     * <p>把它提成公开常量、而不是让调用方各自抄字面量，是因为消费方需要区分<b>三</b>种投影状态：
     * {@code 0L}＝表整体查不到（注册表没登记／镜像未装且 lookup 失败）；本值＝表在但零条目
     * （预设包没进本世界的数据包选择态）；其余＝有定义。RG-01 的可见化判据用的正是第二态与另两态的
     * 分叉，见 {@code DatapackRegistryWiring#probeEmptyDefinitionProjection}。</p>
     */
    public static final long EMPTY_DEFINITION_DIGEST = 0xCBF29CE484222325L;

    /** FNV-1a/64 的素数模子，与 {@link #EMPTY_DEFINITION_DIGEST} 同源，只在混入循环里出现。 */
    private static final long FNV_64_PRIME = 0x100000001B3L;

    public static long definitionDigest(Level level) {
        Registry<WeatherType> registry = registry(level);
        if (registry == null) {
            return 0L;
        }
        List<String> entries = new ArrayList<>();
        for (Identifier id : registry.keySet()) {
            WeatherType type = registry.getOptional(id).orElse(null);
            if (type != null) {
                entries.add(id + "=" + type);
            }
        }
        entries.sort(null);
        long hash = EMPTY_DEFINITION_DIGEST;
        for (String entry : entries) {
            hash = (hash ^ entry.hashCode()) * FNV_64_PRIME;
        }
        return hash;
    }

    /**
     * 当前 {@code weather_type} 投影里的条目数，只用于日志与诊断输出。
     *
     * <p>与 {@link #definitionDigest(Level)} 共用同一个 {@code registry(Level)}，所以两者读到的必然是
     * 同一份投影——这是「条目数」能与「定义指纹」写在同一行、互相印证的前提。返回 {@code -1} 表示表整体
     * 查不到，与 {@code 0}（表在而零条目）刻意不同值，因为这两种状态的原因和解法完全不同。</p>
     *
     * <p>本方法只做 {@code keySet().size()}，不解析任何条目、不触碰区块与群系，可安全用于启动路径。</p>
     */
    public static int definitionCount(Level level) {
        Registry<WeatherType> registry = registry(level);
        return registry == null ? -1 : registry.keySet().size();
    }

    /** 清空解析缓存（服务器启动、配置重载、数据包重载时调用）。 */
    public static void invalidate() {
        CACHE.clear();
        WARNED_BUILTIN.clear();
        WARNED_INCONSISTENT.clear();
    }

    public static void setLocalRegistryMirror(Registry<WeatherType> registry) {
        localRegistryMirror = registry;
        invalidate();
    }

    public static void clearLocalRegistryMirror() {
        localRegistryMirror = null;
        invalidate();
    }

    private static Registry<WeatherType> registry(Level level) {
        Registry<WeatherType> mirror = localRegistryMirror;
        if (mirror != null) return mirror;
        return level == null ? null : level.registryAccess().lookup(REGISTRY_KEY).orElse(null);
    }

    private static List<Identifier> collect(HolderSet.Named<WeatherType> tag) {
        List<Identifier> ids = new ArrayList<>();
        for (Holder<WeatherType> holder : tag) {
            holder.unwrapKey().map(ResourceKey::identifier).ifPresent(ids::add);
        }
        return List.copyOf(ids);
    }
}
