package com.spectrum255.localizedrain.platform.render;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 渲染后端判定的<b>调度器</b>（G2-P3 起）。本类只做三件事：判侧、取反向注入的读取器、把读取失败折成
 * {@link GraphicsApi#UNKNOWN} 快照。它自身<b>不引用任何渲染实现类</b>——没有
 * {@code com.mojang.blaze3d}、没有 {@code com.mojang.renderpearl}、没有 {@code net.minecraft.client}，
 * 因此在专用服务端上加载与校验本类都是安全的（G2-P2 之前的版本把读取体放在这里，靠「嵌套类只在被调用时
 * 才加载」挡风险；26.3 的专用服务端 jar 连 {@code com/mojang/renderpearl/} 都是 0 条目，那层保护太薄）。
 *
 * <p>读取体现在落在两侧 loader 模块的客户端嵌套类里，构造期按 {@code isClient()} 注册进来：
 * <ul>
 *   <li>{@code FabricPlatformHelper.ClientRenderBackendReader}（{@code isClient()} 由
 *       {@code FabricLoader.getEnvironmentType()} 提供）</li>
 *   <li>{@code NeoForgePlatformHelper.ClientRenderBackendReader}（{@code isClient()} 由
 *       {@code FMLEnvironment.getDist()} 提供）</li>
 * </ul>
 * 两份实现体保持逐行一致（后端抽象是原版 {@code renderpearl}，与加载器无关），差异只在注释指向的取证。
 *
 * <p><b>读取器实现的取证约束（两侧实现都必须遵守，这里是单一出处）</b>：
 * <ul>
 *   <li>{@code RenderSystem.tryGetDevice()} 字节码只有一条 {@code getstatic DEVICE; areturn}，即
 *       <b>可能返回 null</b>；{@code RenderSystem.getDevice()} 在同一字段为 null 时抛
 *       {@code IllegalStateException("Can't getDevice() before it was initialized")}。只用前者。</li>
 *   <li>{@code RenderSystem.getBackendDescription()} <b>判不出后端</b>——字节码实现是
 *       {@code "LWJGL version %s"}，只有 LWJGL 版本（它早先被列为候选判据，G2-P1 已证伪；
 *       同一结论在 {@link GraphicsApi} 的类注释里就近写着，两处不得各自漂移）。</li>
 *   <li>生效后端名 = {@code GpuDevice.getDeviceInfo().backendName()}；{@code GlBackend#getName()} 与
 *       {@code VulkanBackend#getName()} 的字节码常量分别是 {@code "OpenGL"} 与 {@code "Vulkan"}，
 *       原版自己就用它判后端（{@code GpuWarnlistManager} 里 {@code backendName().equals("OpenGL")}）。</li>
 *   <li>刻意<b>不调用</b> {@code VulkanBackend.checkBackendAvailable()}：它是 {@code Minecraft} 在启动期
 *       用一次的探测，字节码路径 {@code loadLibrary() -> checkBackendAvailableWithLoadedLibrary() ->
 *       unloadLibrary()}，事后调用会在 Vulkan 已生效的会话里卸载 Vulkan loader 库，属破坏性副作用。
 *       同理不读 {@code Minecraft.backendCreationException}——该字段是 {@code private}，且只在偏好为
 *       {@code DEFAULT} 时被赋值。结论：<b>「为什么退回」拿不到，只有「有没有退回」拿得到</b>
 *       （{@link RenderBackendInfo#isFallback()}）。</li>
 *   <li>偏好来自 {@code Minecraft.options.preferredGraphicsBackend()}（{@code OptionInstance<
 *       PreferredGraphicsApi>}），且偏好≠生效：{@code Minecraft} 会按 {@code getBackendsToTry()}
 *       逐个尝试并在上次启动不干净时改写偏好，所以任何「我在 Vulkan 上」的判断只看
 *       {@link RenderBackendInfo#active()}。</li>
 * </ul>
 * 以上签名全部取自 {@code javap} 于 NeoForge 侧的 vanilla-patched 编译视图（即 {@code :neoforge:compileJava}
 * 实际解析到的那枚 patched 产物；它由构建生成、路径随构建变化，故不写死路径。按 C-56 只认这一枚视图，
 * 不认 {@code neoformruntime} 下的中间缓存），非推断。
 *
 * <p>本类线程安全：读取器用 {@link AtomicReference} 首次胜出注册，读取只取一次引用。
 */
public final class RenderBackendProbe {

    private static final AtomicReference<RenderBackendReader> READER = new AtomicReference<>();

    private RenderBackendProbe() {
    }

    /**
     * 注册客户端读取器。只应在客户端环境调用（两侧平台实现的构造器里由 {@code isClient()} 把关）。
     *
     * <p>重复调用是安全的：首个注册者胜出，后续调用被忽略而不是覆盖——后端在会话内不会切换，
     * 覆盖只会让「谁提供了这份快照」变得不可追踪。
     *
     * @param reader 读取器，{@code null} 时静默忽略（不让调用方用一个空实现把状态清掉）
     */
    public static void registerReader(RenderBackendReader reader) {
        if (reader == null) {
            return;
        }
        READER.compareAndSet(null, reader);
    }

    /** @return 是否已有读取器注册；专用服务端上恒为 {@code false}，诊断输出里用来区分「服务端」与「接线漏了」 */
    public static boolean isReaderRegistered() {
        return READER.get() != null;
    }

    /**
     * 读取当前生效后端与用户偏好。
     *
     * <p>本方法不抛异常：任何底层失败都折成 {@link GraphicsApi#UNKNOWN} + {@code note}，由调用方决定
     * 是拒绝启用体积渲染还是仅记录诊断。可以在任意线程调用；渲染器初始化完成前拿到的必然是 UNKNOWN，
     * 建议客户端初始化早期取一次并缓存。
     *
     * @param clientSide 当前是否物理客户端。由平台实现提供（NeoForge {@code FMLEnvironment.getDist()}、
     *                   Fabric {@code FabricLoader.getEnvironmentType()}），common 不得自行判断
     * @return 后端能力快照，永不为 null
     */
    public static RenderBackendInfo probe(boolean clientSide) {
        if (!clientSide) {
            return RenderBackendInfo.unknown("非客户端环境：专用服务端不初始化 blaze3d 后端");
        }

        RenderBackendReader reader = READER.get();
        if (reader == null) {
            // 这是接线缺陷，不是运行时环境缺陷：必须显式暴露，绝不能退化成「当作 OpenGL」。
            return RenderBackendInfo.unknown("客户端渲染后端读取器未注册：loader 模块需在平台实现构造期调用 "
                    + "RenderBackendProbe.registerReader");
        }

        try {
            RenderBackendInfo info = reader.read();
            if (info == null) {
                return RenderBackendInfo.unknown(reader.getClass().getName() + " 返回 null，违反 RenderBackendReader 契约");
            }
            return info;
        } catch (Throwable failure) {
            // 含 NoClassDefFoundError / ExceptionInInitializerError / NoSuchMethodError：
            // 加载器或原版结构变了要能看清是哪一类，不能静默当 OpenGL。
            return RenderBackendInfo.unknown("读取 renderpearl 设备信息失败: "
                    + failure.getClass().getName() + ": " + failure.getMessage());
        }
    }
}
