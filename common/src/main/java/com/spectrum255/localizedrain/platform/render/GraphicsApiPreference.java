package com.spectrum255.localizedrain.platform.render;

/**
 * 用户（或启动参数）请求的图形后端偏好。与「实际生效后端」是两个不同的量，混用会直接写错渲染分支。
 *
 * <p>取证依据（26.3，本机依赖实测，非推断）：
 * <ul>
 *   <li>选项本体：{@code net.minecraft.client.Options#preferredGraphicsBackend()} 返回
 *       {@code OptionInstance<PreferredGraphicsApi>}（{@code javap} 于本线 common 编译视图的原版类面；
 *       该产物由构建生成、路径随构建变化，不在此锚定）。</li>
 *   <li>{@code net.minecraft.client.PreferredGraphicsApi} = {@code DEFAULT/OPENGL/VULKAN}，
 *       {@code getSerializedName()} 为 {@code "default"/"opengl"/"vulkan"}，且
 *       {@code getBackendsToTry()} 返回 {@code GpuBackend[]}：{@code VULKAN} 时顺序为
 *       {@code {vulkan, gl}}，其余为 {@code {gl, vulkan}}（取证视图 [mc]：{@code Minecraft(GameConfig)}
 *       构造器里 {@code preferredGraphicsBackend.getBackendsToTry()} 就是按这个顺序逐个试的）。</li>
 *   <li>偏好不等于生效：取证视图 [mc] 的 {@code Minecraft(GameConfig)} 构造器里先取
 *       {@code PreferredGraphicsApi preferredGraphicsBackend = forcedGraphicsApi == null
 *       ? this.options.preferredGraphicsBackend().get() : forcedGraphicsApi;}，之后循环
 *       {@code backendsToTry} 逐个 {@code loadLibrary()/createDevice()}，捕获
 *       {@code BackendCreationException} 后回退（同构造器里直到 {@code device == null} 才报错退出那段）。
 *       上一次的启动不干净时还会自动改写偏好：{@code VULKAN → DEFAULT}、{@code DEFAULT → OPENGL}
 *       （同构造器里那句 "Detected unexpected shutdown during last game startup" 的分支）。</li>
 * </ul>
 *
 * <p>已知不可见信息（不是实现偷懒）：启动参数强制的后端存放在
 * {@code net.minecraft.client.main.GameConfig.GameData#forcedGraphicsApi}（{@code GameData} 上的
 * {@code public final @Nullable PreferredGraphicsApi} 字段，视图 [mc]），而 {@code Minecraft} 只在
 * 构造期读它一次、没有保存成字段（{@code Minecraft(GameConfig)} 里
 * {@code PreferredGraphicsApi forcedGraphicsApi = gameConfig.game.forcedGraphicsApi;} 用的是构造参数
 * {@code gameConfig}），所以模组侧无法区分「用户在选项里选了 VULKAN」与「启动参数强制了 VULKAN」。
 * 本枚举因此只描述**选项值**；要判「实际生效」只看 {@link RenderBackendInfo#active()}。
 */
public enum GraphicsApiPreference {

    /** 原版 {@code PreferredGraphicsApi.DEFAULT}：先试 OpenGL，失败再试 Vulkan。 */
    DEFAULT,

    /** 原版 {@code PreferredGraphicsApi.OPENGL}。 */
    OPENGL,

    /** 原版 {@code PreferredGraphicsApi.VULKAN}（26.3 原生 Vulkan，不是第三方替换）。 */
    VULKAN,

    /** 读不到偏好：专用服务端（{@code Options}/{@code Minecraft} 类不存在）、渲染器尚未初始化、或取值是将来新增的常量。 */
    UNAVAILABLE;

    /**
     * 按原版枚举名或序列化名归一化，两者都接受、大小写不敏感。
     *
     * <p>刻意不直接接收 {@code PreferredGraphicsApi}：那会把一个 {@code @OnlyIn(Dist.CLIENT)} 的客户端类
     * 写进平台层的公开签名，专用服务端上任何引用它的代码路径都要额外背类加载风险。字符串在这条线上是
     * 等价的、且更容易被 {@code debugReport()} 直接输出。
     *
     * @param vanillaName {@code PreferredGraphicsApi.name()} 或 {@code getSerializedName()}，允许为 null
     * @return 归一化偏好；无法识别时为 {@link #UNAVAILABLE}
     */
    public static GraphicsApiPreference fromVanillaName(String vanillaName) {
        if (vanillaName == null) {
            return UNAVAILABLE;
        }
        String normalized = vanillaName.trim();
        for (GraphicsApiPreference value : values()) {
            if (value.matches(normalized)) {
                return value;
            }
        }
        return UNAVAILABLE;
    }

    private boolean matches(String candidate) {
        return name().equalsIgnoreCase(candidate) || serializedDisplayName().equalsIgnoreCase(candidate);
    }

    /** 原版 {@code getSerializedName()} 的小写串（{@code UNAVAILABLE} 没有对应原版值，返回空串）。 */
    public String serializedDisplayName() {
        switch (this) {
            case DEFAULT:
                return "default";
            case OPENGL:
                return "opengl";
            case VULKAN:
                return "vulkan";
            default:
                return "";
        }
    }

    /**
     * 该偏好是否「明确要求了某个具体后端」。{@link #DEFAULT} 与 {@link #UNAVAILABLE} 返回 false——
     * 这两种情况下回退到另一个后端不算违背用户意愿。
     */
    public boolean isExplicit() {
        return this == OPENGL || this == VULKAN;
    }
}
