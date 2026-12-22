package com.spectrum255.localizedrain.platform.render;

/**
 * 生效图形设备的种类，取自 {@code com.mojang.renderpearl.api.device.DeviceInfo#type()}。
 *
 * <p>取证依据：{@code javap} 本线 {@code :common:compileJava} 解析到的原版编译视图（该产物由构建生成，
 * 路径随构建变化，不在此锚定），得到 {@code DeviceType extends Enum} 且常量为
 * {@code OTHER / INTEGRATED / DISCRETE / VIRTUAL / CPU}；
 * 原版用它做设备判定（如 {@code net/minecraft/client/renderer/GpuWarnlistManager.java} 读取
 * {@code DeviceInfo} 各字段）。这里按名字映射，避免把客户端枚举写进任何公开签名。
 *
 * <p>用途：体积渲染与后端选择的一致性判据需要「是不是独显」这类信息（{@code DISCRETE}），
 * 而它无法从后端名推出——Vulkan 与 OpenGL 都可能跑在集显上。
 */
public enum DeviceClass {

    /** 核显/集显。 */
    INTEGRATED,

    /** 独显。 */
    DISCRETE,

    /** 虚拟化/远程 GPU（云桌面、RDP、lavapipe 一类）。 */
    VIRTUAL,

    /** 软件渲染（CPU）。 */
    CPU,

    /** 原版报告的其它类型。 */
    OTHER,

    /** 拿不到设备信息（服务端、渲染器未初始化、或将来新增的常量）。 */
    UNKNOWN;

    /**
     * 按 {@code DeviceType.name()} 归一化。
     *
     * @param vanillaTypeName {@code DeviceInfo.type().name()}，允许为 null
     * @return 归一化设备种类；无法识别时为 {@link #UNKNOWN}
     */
    public static DeviceClass fromVanillaName(String vanillaTypeName) {
        if (vanillaTypeName == null) {
            return UNKNOWN;
        }
        String normalized = vanillaTypeName.trim();
        for (DeviceClass value : values()) {
            if (value != UNKNOWN && value.name().equalsIgnoreCase(normalized)) {
                return value;
            }
        }
        return UNKNOWN;
    }
}
