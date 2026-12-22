package com.spectrum255.localizedrain.platform.render;

/**
 * 一次渲染后端能力判定的结果快照。平台层唯一的渲染环境出口，字段全部为加载器无关类型。
 *
 * <p>设计约束（与实机清单项 {@code LR263-LIVE-RD-09} 对应；下面四条逐条在本类的字段与
 * {@link RenderBackendProbe} 的读取约束里有就近落点，改动必须同步核对那两处）：
 * <ul>
 *   <li><b>偏好与实际分开存</b>：{@link #preference()} 是选项值，{@link #active()} 是真正生效的后端。
 *       26.3 的原版选择在 {@code net.minecraft.client.Minecraft} 的构造器 {@code Minecraft(GameConfig)}
 *       里（从读偏好到逐个试建设备那一段，取证视图 [mc]），偏好会被回退改写，
 *       所以任何「我在 Vulkan 上」的判断都必须读 {@code active()}，读 {@code preference()} 是错的。</li>
 *   <li><b>原始串保留</b>：{@link #rawBackendName()} 是 {@code DeviceInfo.backendName()} 的原样返回值。
 *       本机字节码已核实两个后端分别返回 {@code "OpenGL"} 与 {@code "Vulkan"}，但实机仍要求确认退回场景的
 *       返回值形态；保留原始串让那条清单项只需核对映射，不必改动调用方。</li>
 *   <li><b>不可判定要显式表达</b>：拿不到信息时 {@link #active()} 为 {@link GraphicsApi#UNKNOWN} 并带
 *       {@link #note()}，绝不用「默认 OpenGL」凑——那会在 Vulkan 机型上静默走错分支。</li>
 *   <li><b>字段可为 null</b>：{@code DeviceInfo} 是 record，字符串字段没有非空约束；本记录在构造时把它们
 *       统一成 {@code null} 或去掉首尾空白的值，调用方按需 {@code == null} 判断，不做假填充。</li>
 * </ul>
 *
 * <p>本对象是不可变快照，可以安全缓存；但渲染后端可能在「切换视频设置后重启游戏」时改变，
 * 不能在客户端生命周期之外当作常量。
 *
 * @param active        当前生效后端；不可判定时为 {@link GraphicsApi#UNKNOWN}，永不为 null
 * @param rawBackendName {@code DeviceInfo.backendName()} 原始串，未取到时为 null
 * @param deviceName    {@code DeviceInfo.name()}（GPU 名称），未取到时为 null
 * @param vendorName    {@code DeviceInfo.vendorName()}，未取到时为 null
 * @param driverInfo    {@code DeviceInfo.driverInfo()}，未取到时为 null
 * @param deviceClass   设备种类，未取到时为 {@link DeviceClass#UNKNOWN}，永不为 null
 * @param preference    用户偏好（选项值），未取到时为 {@link GraphicsApiPreference#UNAVAILABLE}，永不为 null
 * @param note          判定失败或降级时的说明，正常路径为 null
 */
public record RenderBackendInfo(
        GraphicsApi active,
        String rawBackendName,
        String deviceName,
        String vendorName,
        String driverInfo,
        DeviceClass deviceClass,
        GraphicsApiPreference preference,
        String note) {

    public RenderBackendInfo {
        active = active == null ? GraphicsApi.UNKNOWN : active;
        deviceClass = deviceClass == null ? DeviceClass.UNKNOWN : deviceClass;
        preference = preference == null ? GraphicsApiPreference.UNAVAILABLE : preference;
        rawBackendName = blankToNull(rawBackendName);
        deviceName = blankToNull(deviceName);
        vendorName = blankToNull(vendorName);
        driverInfo = blankToNull(driverInfo);
        note = blankToNull(note);
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 判定失败的返回值。必须带说明：调用方要用 {@code note} 写日志或 debugReport，
     * 否则「UNKNOWN」和「后端真的不存在」在外部无法区分。
     *
     * @param reason 为什么判定不了
     * @return 一个 {@link GraphicsApi#UNKNOWN} 的快照
     */
    public static RenderBackendInfo unknown(String reason) {
        return new RenderBackendInfo(GraphicsApi.UNKNOWN, null, null, null, null,
                DeviceClass.UNKNOWN, GraphicsApiPreference.UNAVAILABLE, reason);
    }

    /** @return 后端是否可判定（{@code active != UNKNOWN}） */
    public boolean isKnown() {
        return active != GraphicsApi.UNKNOWN;
    }

    /** @return 当前是否运行在 26.3 原生 Vulkan 后端上 */
    public boolean isVulkan() {
        return active == GraphicsApi.VULKAN;
    }

    /** @return 当前是否运行在 OpenGL 后端上 */
    public boolean isOpenGl() {
        return active == GraphicsApi.OPENGL;
    }

    /**
     * 用户明确要求的后端没有被满足（回退发生）。
     *
     * <p>{@link GraphicsApiPreference#DEFAULT} 与 {@link GraphicsApiPreference#UNAVAILABLE} 不算回退：
     * 前者本来就允许依次尝试，后者说明我们根本没读到选项。判定不了实际后端时也不算回退（那是
     * {@link #isKnown()} 为 false 的问题），避免在服务端或渲染器未初始化时误报。
     *
     * @return true 表示「偏好是显式的、实际后端已知、且两者不一致」
     */
    public boolean isFallback() {
        if (!preference.isExplicit() || !isKnown()) {
            return false;
        }
        return active != GraphicsApi.fromBackendName(preference.serializedDisplayName());
    }

    /**
     * 一行式诊断串，供 {@code debugReport()} 与日志直接使用。永不抛异常，null 字段渲染成 {@code "?"}。
     *
     * <p>D13 要求两端 {@code depthSource} 之类的环境判断「如实标注实际来源」，本串就是后端部分的落点：
     * 它同时给出实际后端、原始串、偏好、设备与回退标记，读日志的人不需要再猜。
     *
     * @return 形如 {@code backend=Vulkan(raw=Vulkan) preference=Vulkan fallback=false device=... } 的单行文本
     */
    public String describe() {
        StringBuilder sb = new StringBuilder(160);
        sb.append("backend=").append(active.serializedName());
        sb.append("(raw=").append(rawBackendName == null ? "?" : rawBackendName).append(')');
        sb.append(" preference=").append(presentation(preference));
        sb.append(" fallback=").append(isFallback());
        sb.append(" deviceClass=").append(deviceClass);
        sb.append(" device=").append(deviceName == null ? "?" : deviceName);
        if (vendorName != null) {
            sb.append(" vendor=").append(vendorName);
        }
        if (driverInfo != null) {
            sb.append(" driver=").append(driverInfo);
        }
        if (note != null) {
            sb.append(" note=").append(note);
        }
        return sb.toString();
    }

    private static String presentation(GraphicsApiPreference value) {
        return value == GraphicsApiPreference.UNAVAILABLE ? "?" : value.serializedDisplayName();
    }
}
