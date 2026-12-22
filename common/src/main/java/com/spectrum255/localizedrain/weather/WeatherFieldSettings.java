package com.spectrum255.localizedrain.weather;

import com.spectrum255.localizedrain.Constants;

/**
 * 天气场切片的三个可调项，取值来自源线的 {@code Config}（本线尚未移植，929 行的配置层属后续切片）。
 *
 * <p><b>为什么这不是「硬编码配置」</b>：本类只有一个写入点 {@link #apply}，它就是将来配置片的注入缝；
 * 默认值<b>逐项照搬源线 {@code Config.java} 的取值</b>（开＝{@code true}、间隔＝20 tick、半径＝128 格），
 * 不是为了让本切片「默认关掉就不出错」而设的绕过值——源线 {@code weatherFieldEnabled} 默认即 {@code true}
 * （取证：源线 {@code Config.java} 里 {@code weatherFieldEnabled} 的默认值 {@code = true} 及其访问器；
 * 半径默认 {@code 128}、允许区间 {@code 16..128}；间隔默认 {@code 20}、允许区间
 * {@code 4..100}）。门禁 {@code G-FIELD-07} 钉住这三个默认值，改任何一个都要连带改判据。</p>
 *
 * <p><b>钳位不在这里做</b>：源线是在<b>使用点</b>钳位（{@code Math.max(4, Config.weatherFieldIntervalTicks())}
 * 与 {@code Mth.clamp(Config.weatherFieldRadius(), 16, 128)}，源线 {@code weather/WeatherFieldService.java}
 *  的采样点），
 * 本线保持同一位置，因此 {@link #apply} 接受原始值，越界由 {@link WeatherFieldService} 归一。
 * 这样配置片即使写入非法值，运行期表现也与源线一致，不会出现「两处钳位互相吞掉」的差异。</p>
 *
 * <p><b>热更新口径</b>：配置片重写后立即生效——间隔/半径变化不需要清节流表，因为节流判据是
 * 「距上次发送的时间」，下一次 tick 就按新值比较（源线同理会自愈）。源线在<b>天气模式切换</b>时额外调
 * {@code WeatherFieldService.reset()}（源线 {@code weather/WeatherManager.java} 的模式切换处），那一步归 {@code WeatherManager}
 * 移植片接，不在这里做。</p>
 */
public final class WeatherFieldSettings {

    /** 源线 {@code Config.java} 里 {@code weatherFieldEnabled} 的默认值：功能默认开启，本线不得改成默认关闭。 */
    public static final boolean DEFAULT_ENABLED = true;

    /** 源线 {@code Config.java} 里 {@code weatherFieldIntervalTicks} 的默认值；允许区间 {@code 4..100}（使用点仍会 {@code Math.max(4, ...)}）。 */
    public static final int DEFAULT_INTERVAL_TICKS = 20;

    /** 源线 {@code Config.java} 里 {@code weatherFieldRadius} 的默认值；允许区间 {@code 16..128}（使用点仍会 clamp）。 */
    public static final int DEFAULT_RADIUS = 128;

    private static volatile boolean enabled = DEFAULT_ENABLED;
    private static volatile int intervalTicks = DEFAULT_INTERVAL_TICKS;
    private static volatile int radius = DEFAULT_RADIUS;
    /** 是否被外部（配置层）写入过；{@code /lr} 一类诊断用它区分「默认值」与「配置值」。 */
    private static volatile boolean customized;

    private WeatherFieldSettings() {
    }

    /** 是否推送天气场（源线 {@code Config.weatherFieldEnabled()}）。 */
    public static boolean enabled() {
        return enabled;
    }

    /** 每玩家最小重采间隔（tick）（源线 {@code Config.weatherFieldIntervalTicks()}）。 */
    public static int intervalTicks() {
        return intervalTicks;
    }

    /** 采样半径（格），决定场边长（源线 {@code Config.weatherFieldRadius()}）。 */
    public static int radius() {
        return radius;
    }

    /** 配置层是否已接管这三项（未接管时用的是源线默认值，属移植期现状）。 */
    public static boolean customized() {
        return customized;
    }

    /**
     * 由配置切片（全局默认 / 每存档 / 数据包三层合并后的结果）写入。
     * 本方法<b>不做钳位</b>，理由见类注释；不要在领域代码里调用它。
     */
    public static void apply(boolean newEnabled, int newIntervalTicks, int newRadius) {
        enabled = newEnabled;
        intervalTicks = newIntervalTicks;
        radius = newRadius;
        customized = true;
        Constants.LOG.info("天气场可调项已更新：enabled={}，intervalTicks={}，radius={}",
                newEnabled, newIntervalTicks, newRadius);
    }

    /** 回到源线默认值（配置层卸载/换存档时的兜底；不属于源线行为，仅为诊断可复现）。 */
    public static void resetToDefaults() {
        enabled = DEFAULT_ENABLED;
        intervalTicks = DEFAULT_INTERVAL_TICKS;
        radius = DEFAULT_RADIUS;
        customized = false;
    }
}
