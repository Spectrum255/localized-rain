package com.spectrum255.localizedrain.platform.debug;

import com.spectrum255.localizedrain.Constants;
import com.spectrum255.localizedrain.api.DimensionWindProfile;
import com.spectrum255.localizedrain.api.DimensionWindProfiles;
import com.spectrum255.localizedrain.api.WeatherTypes;
import com.spectrum255.localizedrain.platform.Services;
import com.spectrum255.localizedrain.platform.network.LrNetworkProtocol;
import com.spectrum255.localizedrain.platform.services.IPlatformHelper.BuiltinDatapackMount;
import com.spectrum255.localizedrain.storm.StormData;
import com.spectrum255.localizedrain.weather.BuiltinPresetDatapack;
import com.spectrum255.localizedrain.weather.WeatherSaveSpec;
import net.minecraft.core.Registry;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.repository.PackRepository;

/**
 * {@code devDebug} 开发者诊断面的<b>唯一出口</b>（第卅一轮 G3-8F 件①，设计稿落码）。
 *
 * <p>本类只做一件事：在开关打开时，于服务端生命周期点补<b>一行</b> INFO 摘要，把「数据包定义投影到底读到了
 * 什么」这件事从「要靠断点或加临时日志」变成「日志里直接能读」。它与 RG-01 的 B 案可见化是两套东西，
 * 且都必须保留：B 案那条 WARN 是<b>判据型</b>输出（投影为空且预设包已挂载才打），<b>不受本开关控制</b>；
 * 本类是<b>全量读数</b>输出（打开就打，关闭就静默），用来区分「投影非空但偏少」「挂载态与预期不符」
 * 这类不会被判据捕获的形态。两者共用同一批出口，因此读数不可能互相矛盾。</p>
 *
 * <p><b>开关载体的选择（本波裁量，与早期设计稿不同处已写明）</b>：设计稿原打算把开关交给
 * {@code platform/config} 的 TOML 读取器，再由 {@code /lrdebug} 命令双向写。现读事实是两头的载体都还没有：
 * {@code platform/config} 里只有 {@code ConfigPaths} 定义了三枚文件名、没有任何解析者；本线
 * {@code src/main} 也没有任何命令注册调用点（{@code Services#PLATFORM} 的注册接缝两侧实现齐备但生产侧零消费）。
 * 因此本波的开关只由 <b>JVM 启动参数</b> {@code -Dlocalizedrain.devDebug=true} 承载，在类初始化时读一次并
 * 冻结成 {@code static final}。这样同时满足四条硬约束：默认关闭（属性缺省即假）；不进任何用户可见配置面、
 * GUI、语言文件（没有配置项、没有界面、没有 lang 键，用户无法在数据包菜单里看到它）；
 * 关闭态与现行为逐字等价（唯一的运行期分支是方法体第一行的提前返回，没有任何判定、回落或仲裁读它）；
 * 开关读取与线程无关（不存在「在非主线程读配置再决定行为」的窗口）。</p>
 *
 * <p><b>命令面本波刻意不落</b>：命令是玩家可发现的界面，属「用户可见配置面」这一档的争议对象，且 26.3 的
 * 命令权限 API 本席尚未逐字取证。与其凭记忆写一枚权限节点（写错就是越权面），不如把命令留到权限面取证之后
 * 单独一波——本类的 {@code format} 已经把「读数」与「出口」分开，接命令时只需换调用点，不必改读数逻辑。</p>
 *
 * <p><b>读数边界</b>：只走既有公开出口（{@code WeatherTypes} 的投影读数、{@code DimensionWindProfiles}
 * 的注册表读数、{@code Services#PLATFORM} 的挂载台账、原版包仓库的规模计数、三条版本标尺常量）。
 * 不调用任何按位置的查询，因此不会触发区块加载；不打印坐标、玩家名、世界名、存档路径或任何凭据——
 * 包仓库只打印<b>条目枚数</b>而不打印 id，正是因为 id 可能含用户自加的存档文件名。</p>
 */
public final class WeatherDebugReport {

    /** 开关载体键（JVM 系统属性）。本线没有任何配置文件、界面或语言文件读取这个键。 */
    public static final String PROPERTY = "localizedrain.devDebug";

    /** 诊断行前缀，实机检索用；与 B 案判据行共用 {@code [localizedrain]} 首段。 */
    private static final String LINE_PREFIX = "[localizedrain] devDebug ";

    /** 挂载详情回显长度上界：失败原因可能带异常全文，截断是为了不淹没日志，不是为了藏信息。 */
    private static final int DETAIL_LIMIT = 96;

    /** 类初始化时读一次，之后不再变——这是「关闭态逐字等价」能靠一行提前返回成立的前提。 */
    private static final boolean ENABLED = parseFlag(System.getProperty(PROPERTY));

    private WeatherDebugReport() {
    }

    /** 现役开关读数。除日志出口外，本线没有任何行为判定读它。 */
    public static boolean enabled() {
        return ENABLED;
    }

    /**
     * 开关取值解析（纯函数，可离线断言）。只有 {@code true} 算开（忽略大小写与首尾空白）；
     * {@code null}、空串、{@code 1}、{@code yes} 一律算关——宁可让「写错的开」静默失效，
     * 也不要让「写错的关」被当成开着而多打日志。
     */
    public static boolean parseFlag(String raw) {
        return raw != null && "true".equalsIgnoreCase(raw.trim());
    }

    /**
     * 服务端生命周期点的诊断摘要出口。{@code stage} 沿用调用点的阶段名，使诊断行与判据行能按同一词根对齐。
     *
     * <p>关闭时首行即返回：不取 {@code overworld()}、不查注册表、不碰包仓库、不构造字符串。
     * 调用点只有服务端生命周期回调（服务端启动完成、全局数据包同步），都在服务端主线程上，
     * 因此这里读到的世界状态与同一点的判据读数同帧。</p>
     */
    public static void logServerStage(String stage, MinecraftServer server) {
        if (!ENABLED) {
            return;
        }
        if (server == null) {
            return;
        }
        ServerLevel level = server.overworld();
        Registry<DimensionWindProfile> windRegistry = DimensionWindProfiles.registry(level);
        BuiltinDatapackMount mount = Services.PLATFORM.getBuiltinDatapackMount(BuiltinPresetDatapack.PACK_ID);
        PackRepository repository = server.getPackRepository();
        Constants.LOG.info("{}{}", LINE_PREFIX, format(stage,
                WeatherTypes.definitionCount(level),
                WeatherTypes.definitionDigest(level),
                windRegistry == null ? -1 : windRegistry.keySet().size(),
                String.valueOf(mount),
                Services.PLATFORM.getBuiltinDatapackMountDetail(BuiltinPresetDatapack.PACK_ID),
                repository.getAvailableIds().size(),
                repository.getSelectedIds().size(),
                LrNetworkProtocol.PLAY_PROTOCOL,
                WeatherSaveSpec.WEATHER_SAVE_DATA_VERSION,
                StormData.DATA_VERSION));
    }

    /**
     * 摘要行的形状。与 {@link #logServerStage(String, MinecraftServer)} 分开是为了能被离线单测直接钉形状：
     * 本线没有可用的 {@code MinecraftServer}，读数侧只能靠源码面断言，而这一侧能跑真值。
     *
     * <p>三态在此必须可区分：{@code weatherCount} 或 {@code windCount} 为负表示「表整体查不到」，
     * 定义指纹等于空集初值表示「表在而零条目」，两者原因与解法完全不同，合并成一种就等于没诊断。</p>
     */
    public static String format(String stage, int weatherCount, long weatherDigest, int windCount,
            String mountState, String mountDetail, int availablePacks, int selectedPacks,
            String networkRuler, int weatherSaveRuler, int stormSaveRuler) {
        StringBuilder out = new StringBuilder(224);
        out.append(stage).append("：weather_type 条目=").append(countLabel(weatherCount));
        out.append(" 定义指纹=").append(Long.toHexString(weatherDigest));
        if (weatherCount < 0) {
            out.append("(表整体查不到)");
        } else if (weatherDigest == WeatherTypes.EMPTY_DEFINITION_DIGEST) {
            out.append("(空集初值：表在而零条目)");
        }
        out.append("；dimension_wind_profile 条目=").append(countLabel(windCount));
        out.append("；包仓库 available=").append(availablePacks).append(" selected=").append(selectedPacks);
        out.append("；预设包挂载=").append(mountState);
        if (mountDetail != null && !mountDetail.isEmpty()) {
            out.append(" 挂载详情=").append(singleLine(mountDetail));
        }
        out.append("；标尺 网络=").append(networkRuler)
                .append(" 天气存档=").append(weatherSaveRuler)
                .append(" 风暴存档=").append(stormSaveRuler);
        return out.toString();
    }

    /** 负值＝表查不到；非负＝条目枚数。与 {@code WeatherTypes#definitionCount} 的约定同源。 */
    private static String countLabel(int count) {
        return count < 0 ? "查不到" : String.valueOf(count);
    }

    /** 把多行详情压成一行并截断，保证「一次生命周期点最多一行」这条承诺不被详情内容破坏。 */
    private static String singleLine(String raw) {
        String flat = raw.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ');
        return flat.length() <= DETAIL_LIMIT ? flat : flat.substring(0, DETAIL_LIMIT) + "…(已截断)";
    }
}
