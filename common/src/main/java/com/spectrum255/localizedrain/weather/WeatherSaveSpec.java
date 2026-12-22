package com.spectrum255.localizedrain.weather;

/**
 * 天气存档面的<b>结构版本声明</b>（三条版本标尺里的第二条，D18／D55／D86）。
 *
 * <p>为什么需要这么一枚类：本线的天气状态由 {@code WeatherLayer} 与区域天气列承载，
 * <b>没有任何盘上写入点</b>——既没有 {@code SavedData}，也没有 {@code putInt("version", ...)} 的信封字段。
 * 「天气存档 = 1」这条口径此前只活在规则面与台账里，读代码的人无从对照，
 * 极易被误读成「已落码」（D55 补这枚常量的直接原因）。本类就是那枚可被门禁指到的声明点。</p>
 *
 * <p><b>取值口径</b>：{@code 1} 是首版号，不是兼容号。D3 已裁本线<b>不读旧档、不写迁移</b>，
 * 源线同名存档（其持有类在本线被 STR-04 明令禁止引用）不承担升级义务。只有天气存档的 codec 字段表
 * 真发生变化时才允许 {@code +1}，且必须同批做两件事：旧数据处置（迁移或显式丢弃）与旧客户端守卫
 * （{@code canSend} 一类拒发分支）。网络协议标尺与风暴存档标尺各自独立，不随本值联动。</p>
 *
 * <p><b>本常量的现存义务</b>：它是声明值。真正给天气状态落盘的那一波必须做三件事，
 * 且第一件会让门禁 {@code CommonStructuralGatesTest} 的 STR-03⑤ 由绿转红（该断言现在钉的是
 * 「天气侧没有任何 {@code putInt} 版本写入」），届时要同步改判据而不是绕过它：
 * <ol>
 *   <li>在 {@code weather} 包里按 {@code SavedDataType} 注册带命名空间的存档 id，并写出 {@code version} 信封；</li>
 *   <li>把 STR-03⑤ 的「零写入」断言改判为「至少一处写入且读侧带版本判定」；</li>
 *   <li>在实机清单里补一条旧档升级／不读旧档的复核项。</li>
 * </ol></p>
 */
public final class WeatherSaveSpec {

    /**
     * 天气存档结构版本（声明值，本线无盘上写入点）。命名里同时带 {@code SAVE} 与 {@code VERSION}
     * 是有意的：存档标尺的门禁针（STR-03④／⑤）按「名字含 SAVE／DATA_VERSION 族」定位定义点，
     * 与 {@code storm/StormData#DATA_VERSION} 的命名不再对称是换取机检可行性的结果（D86 已认）。
     */
    public static final int WEATHER_SAVE_DATA_VERSION = 1;

    private WeatherSaveSpec() {
    }
}
