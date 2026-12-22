package com.spectrum255.localizedrain.weather;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

/**
 * 天气场的<b>数据来源接缝</b>：{@link WeatherFieldService} 负责「按格子采样 → 量化 → 调色板 → RLE → 节流发送」，
 * 但「这个坐标上的天气是什么」它自己不知道——那份状态在源线属于
 * {@code weather/BiomePatches.cachedPatchAt}（群系片解析，源线 {@code BiomePatches} 的列缓存查表入口）
 * 与 {@code weather/WeatherManager.data(level).get(patch)}（片天气状态，源线宿主类 2065 行）两处，
 * 本线都<b>尚未移植</b>——这正是本接缝存在的唯一理由：来源未安装时 {@link WeatherFieldService}
 * 整体不发包并计数告警，而不是发一张全晴的假场。
 *
 * <p>为什么用接缝而不是在 {@code weather/} 里放一份假的天气状态读取：源线的算法要求「只读缓存、绝不触发区块加载」
 * （取证：源线 {@code BiomePatches.cachedColumn} 只做列缓存表查表，键为打包后的列坐标，
 * 见源线 {@code BiomePatches} 里那张列缓存表的取列方法），
 * 这个前提只能由持有缓存的那一片来实现。我若在此处写「返回晴天」的实现，就是把「未接线」伪装成「已实现」，
 * 而且会让客户端收到一张<b>全晴的天场</b>——比收不到更糟。因此本接口在无实现时，
 * {@link WeatherFieldService#tick} 直接不发送并计数告警（源线无此形态：源线总能查到 {@code BiomePatches}）。
 *
 * <p><b>安装方式</b>：{@code WeatherManager} 移植片在自己的初始化里调
 * {@link WeatherFieldService#installSource(WeatherFieldSource)} 一次即可；本线不允许运行期换实现，
 * 因此不提供卸载。</p>
 *
 * <p><b>调用线程</b>：只在服务端主线程（level tick 内）调用；实现方可以复用非线程安全的缓存结构。</p>
 */
public interface WeatherFieldSource {

    /**
     * 读一个采样点的天气。<b>必须是纯缓存读</b>：不得 {@code getChunk} / {@code getBlockState} /
     * {@code getBiome} / {@code getHeightmap} 之类会加载或生成区块的访问（红线：采样路径不得触发区块加载，
     * 本条由门禁 {@code G-FIELD-01} 静态钉住）。
     *
     * <p><b>返回 {@code null} 的三种情形都必须返回 {@code null}</b>，由调用方按晴天处理（源线同一口径：
     * {@code patch == null ? null : data.get(patch)} 再 {@code isWeatherActive()} 判活，
     * 见源线 {@code weather/WeatherFieldService.java} 的采样点那三行）：
     * <ol>
     *   <li>该列未被扫描 / 区块未加载（源线 {@code cachedColumn} 未命中）；</li>
     *   <li>该高度没有群系段（源线 {@code segmentAt} 未命中）；</li>
     *   <li>该片存在但天气未生效（源线 {@code !state.isWeatherActive()}）。</li>
     * </ol>
     * 未加载区域按晴天处理，<b>不得</b>为了补全这一格去扫描区块，也不得产出「强度尖峰」。</p>
     *
     * <p><b>仲裁口径</b>：返回的 {@code forced} 与类型必须体现 {@code manual / forced / frozen} 的仲裁结果
     * （{@code frozen} 的片应当原样返回其存档值，不被自然演变覆盖）。CLEAR 不能作为扩散源——那是
     * {@code WeatherManager} 侧的写入语义，本接口只读，不改变它。</p>
     *
     * @param level 当前服务端维度（调用方已保证是 {@link ServerLevel}，实现方不要再取别的维度）
     * @param pos   采样方块坐标（每 {@code CELL_SIZE} 方块的格心，见 {@link WeatherFieldService}）
     * @return 生效中的天气样本；无缓存或未生效返回 {@code null}
     */
    Sample sampleAt(ServerLevel level, BlockPos pos);

    /**
     * 未量化的原始天气样本——量化（8 档雨 / 2 档雷）是<b>网络编码口径</b>，由
     * {@link WeatherFieldService} 统一完成，实现方不要在这里自行取整，否则客户端拿到的浓淡会与源线不一致
     * （源线取证：量化写在 {@code weather/WeatherFieldService.java} 的采样点，不在 {@code WeatherData} 里）。
     *
     * @param typeId      天气类型 id（{@code localizedrain:clear} 之类）；未生效时不要构造本对象，直接返回 {@code null}
     * @param rainLevel   雨量 0–1（超界会被 {@link WeatherFieldService} 按源线口径夹到 0–255 档）
     * @param thunderLevel 雷量 0–1
     * @param forced      是否为强制/手动天气（客户端据此改变混合行为，源线 {@code state.isForced()}）
     */
    record Sample(Identifier typeId, float rainLevel, float thunderLevel, boolean forced) {
    }
}
