package com.spectrum255.localizedrain.platform.render;

/**
 * 渲染后端读取器：把「真正会碰 {@code com.mojang.blaze3d} / {@code com.mojang.renderpearl} /
 * {@code net.minecraft.client} 的代码」留在只有客户端才会加载到的地方。
 *
 * <p><b>为什么需要这一层间接（G2-P3 的结构性理由，实测非推断）</b>：MC 26.3 的专用服务端 jar 里
 * {@code net/minecraft/client/}、{@code com/mojang/blaze3d/}、{@code com/mojang/renderpearl/}
 * 三个包的条目命中数<b>全为 0</b>（复核方式：对专用服务端产物数这三个包的路径前缀——取证样本是服务端
 * jar 内嵌的 {@code META-INF/versions/26.3/server-26.3.jar}，读数 18557 个条目、三包命中 0；那枚 jar
 * 由依赖解析生成、路径随构建变化，所以不写成静态取证锚）。也就是说后端探针的<b>全部</b>
 * 读取代码——不只用户偏好那部分——在专用服上都是 {@code NoClassDefFoundError} 候选。因此
 * {@code common} 主源码（两侧 loader jar 都会编进去、服务端也一定会加载 {@code Services} 与
 * {@code IPlatformHelper} 的实现）不应静态持有这些类，改由本接口把读取动作反向注入进来。
 *
 * <p><b>注册时机契约</b>：由两侧 {@code *PlatformHelper} 的构造器在 {@code isClient()} 为真时调用
 * {@link RenderBackendProbe#registerReader(RenderBackendReader)}。{@code Services.PLATFORM} 是
 * {@code ServiceLoader} 懒加载、且两侧 mod 入口都在 mod 构造／初始化期显式触碰它，所以任何
 * {@code getRenderBackend()} 调用都晚于注册。专用服务端上永远不注册，探针因此永不触碰客户端类。
 *
 * <p><b>可扩展性（体积渲染红线 D13/D14 的接缝）</b>：本接口是 {@code VolumeBackend} 工厂唯一的
 * 「环境输入」来源。将来按后端分派的 {@code VolumeBackendFactory}（源线对应
 * {@code SRC/client/volume/VolumeBackendFactory.java} 的 {@code create()}：先按
 * {@code options.graphicsMode()} 与 {@code vulkanmod} 的版本精确匹配分派，再用 {@code Class.forName}
 * 反射装载 Vulkan 代理）
 * 应放在 loader 侧的客户端可达位置，用 {@code Services.PLATFORM.getRenderBackend()} 取快照后分派，
 * 并且用 {@code Class.forName} 反射装载具体后端——源线就是这么避免把 Vulkan 后端类硬编进
 * {@code OpenGL} 分支的。common 侧只需依赖 {@link RenderBackendInfo} 与
 * {@link GraphicsApi}／{@link DeviceClass} 这些无客户端依赖的中立类型。
 */
public interface RenderBackendReader {

    /**
     * 读取当前生效后端与用户偏好。
     *
     * <p>实现约束（{@link RenderBackendProbe} 会再兜一层，但语义要在源头就成立）：
     * <ul>
     *   <li>不得返回 {@code null}；读不到时返回 {@link RenderBackendInfo#unknown(String)} 并写清原因。</li>
     *   <li>不得用「默认 OpenGL」兜底——那会在 Vulkan 机型上静默走错渲染分支。</li>
     *   <li>允许抛异常：探针会把它折成 {@link GraphicsApi#UNKNOWN} + {@code note}。但更建议实现自己折，
     *       因为实现手里才有最准确的失败原因。</li>
     *   <li>只读、幂等、不改变任何渲染状态：尤其<b>不得</b>调用
     *       {@code VulkanBackend.checkBackendAvailable()}，它会在探测后卸载 Vulkan loader 库
     *       （取证见 {@link RenderBackendProbe} 的类注释）。</li>
     * </ul>
     *
     * @return 后端能力快照，永不为 {@code null}
     */
    RenderBackendInfo read();
}
