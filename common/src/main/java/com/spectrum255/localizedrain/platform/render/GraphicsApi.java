package com.spectrum255.localizedrain.platform.render;

/**
 * 26.3 原版渲染后端的归一化取值。
 *
 * <p>取证依据（26.3 原版编译视图，非推断）：MC 26.3 的图形后端抽象是 bundled 在原版产物里的
 * {@code com.mojang.renderpearl}（复核方式：在 {@code :common:compileJava} 解析到的 vanilla 类面上数该包，
 * 取证时读到 268 个条目、146 个顶层类；这枚 jar 由构建生成、路径随构建变化，故不在此锚定具体路径），
 * OpenGL 与 Vulkan 两套后端同时存在：
 * <ul>
 *   <li>{@code com.mojang.renderpearl.backend.opengl.GlBackend#getName()} 字节码返回常量
 *       {@code "OpenGL"}（{@code javap -c} 实测，ldc #7）。</li>
 *   <li>{@code com.mojang.renderpearl.backend.vulkan.VulkanBackend#getName()} 字节码返回常量
 *       {@code "Vulkan"}（同上）。</li>
 *   <li>{@code com.mojang.renderpearl.api.device.DeviceInfo#backendName()} 就是这个 name 落进
 *       {@code DeviceInfo} 的字段；原版自己用它判后端：
 *       {@code net/minecraft/client/renderer/GpuWarnlistManager} 在其告警表的 {@code apply()} 里用
 *       {@code if (deviceInfo.backendName().equals("OpenGL"))} 判后端（视图 [mc] 与 [vp] 一致）；
 *       {@code net/minecraft/client/Minecraft.java} 的构造器 {@code Minecraft(GameConfig)} 里，
 *       {@code RenderSystem.initRenderer(device)} 之后紧接着用 {@code deviceInfo.backendName()} 打后端日志，
 *       {@code Minecraft#run()} 的 telemetry 段又用 {@code TelemetryProperty.BACKEND_NAME} 上报它
 *       （两处均视图 [mc]）。</li>
 * </ul>
 *
 * <p>注意：{@code RenderSystem.getBackendDescription()} <b>不能</b>用来区分后端——它的字节码实现是
 * {@code String.format(Locale.ROOT, "LWJGL version %s", Version.getVersion())}，返回的只有 LWJGL
 * 版本串，不含 Vulkan/OpenGL 信息。它早先被列作「运行期判据候选」，本轮静态取证已证伪；
 * 本枚举的唯一依据是 {@code DeviceInfo#backendName()}，归一化入口见 {@link #fromBackendName(String)}。
 */
public enum GraphicsApi {

    /** 当前生效后端是 OpenGL（{@code GlBackend}）。 */
    OPENGL,

    /** 当前生效后端是 26.3 原生 Vulkan（{@code VulkanBackend}），不是任何第三方 Vulkan 替换品。 */
    VULKAN,

    /**
     * 拿不到判定依据：专用服务端（不初始化渲染器）、渲染器尚未初始化（{@code tryGetDevice()} 返回 null）、
     * 或者后端名是将来某个我们还不认识的字符串。
     */
    UNKNOWN;

    /**
     * 把 {@code DeviceInfo.backendName()} 归一化到本枚举。
     *
     * <p>刻意用 {@code equalsIgnoreCase} 而不是 {@code equals}：{@code LR263-LIVE-RD-09} 要求实测
     * 「偏好 VULKAN 但退回 OPENGL」时的返回值形态，而 {@code "OpenGL"} / {@code "Vulkan"} 两个字面量
     * 虽然在本机字节码里已核实，但大小写属于后端实现的展示细节，不该让判定逻辑依赖它。原始串始终由
     * {@link RenderBackendInfo#rawBackendName()} 保留，判定不确定时不猜而是回 {@link #UNKNOWN}。
     *
     * @param backendName {@code DeviceInfo.backendName()} 的返回值，允许为 null
     * @return 归一化后端；无法识别时为 {@link #UNKNOWN}
     */
    public static GraphicsApi fromBackendName(String backendName) {
        if (backendName == null) {
            return UNKNOWN;
        }
        String normalized = backendName.trim();
        if (normalized.isEmpty()) {
            return UNKNOWN;
        }
        if (VULKAN.serializedName().equalsIgnoreCase(normalized)) {
            return VULKAN;
        }
        if (OPENGL.serializedName().equalsIgnoreCase(normalized)) {
            return OPENGL;
        }
        return UNKNOWN;
    }

    /** 与 renderpearl 后端 {@code getName()} 对齐的规范串（{@code "OpenGL"} / {@code "Vulkan"}）。 */
    public String serializedName() {
        switch (this) {
            case OPENGL:
                return "OpenGL";
            case VULKAN:
                return "Vulkan";
            default:
                return "Unknown";
        }
    }
}
