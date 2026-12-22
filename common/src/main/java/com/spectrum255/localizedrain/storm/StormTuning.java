package com.spectrum255.localizedrain.storm;

import net.minecraft.util.Mth;

/** 风暴系统的共享常量：领域层单一来源，网络包只做引用。 */
public final class StormTuning {
    private StormTuning() {}

    /** 风暴消亡淡出固定 tick 数；服务端计时与客户端平滑共用。 */
    public static final int FADE_TICKS = 100;

    /**
     * 风暴速度的绝对上限（格/tick），与风场 {@code windInitialSpeed} 的上限 200 格/秒一致。
     * 超过 10 格/tick 的风暴每 tick 跨过 0.6 个区块，距离回收、覆盖判定与客户端插值都会失真；
     * 更极端的值（1e9）还会让手动风暴永远回收不掉、白占维度名额。所有速度写入入口共用本钳制。
     *
     * <p>数值与语义逐字照搬源线 {@code SRC/storm/StormObject.java} 里 {@code MAX_VELOCITY}
     * 的声明与其注释（同一文件还有配套用法 {@code clampVelocity(double)}；源线把它放在 {@code StormObject} 里，
     * 因为那是唯一使用者）。本线 G2-S4 先落存档层：{@link StormSaveEntry} 读档要钳速度，
     * S-C 移植 {@code StormObject} 的运动与分裂/合并、S-E 移植 {@code WindField} 与 API 写入时，
     * <b>必须引用这里的单一来源，不要再声明第二个 {@code MAX_VELOCITY}</b>
     * （设计稿台账 I-4「同一常量两处定义」就是这么来的）。</p>
     */
    public static final double MAX_VELOCITY = 10.0D;

    /**
     * 非有限值归零，并按 {@link #MAX_VELOCITY} 收敛；分裂/合并/读档/API 都必须经过它。
     * 实现与源线 {@code StormObject.clampVelocity(double)}（SRC {@code :132-135}）逐字符一致。
     */
    public static double clampVelocity(double value) {
        return Mth.clamp(Double.isFinite(value) ? value : 0.0D, -MAX_VELOCITY, MAX_VELOCITY);
    }
}
