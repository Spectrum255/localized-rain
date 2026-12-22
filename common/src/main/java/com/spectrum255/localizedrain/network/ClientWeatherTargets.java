package com.spectrum255.localizedrain.network;

/**
 * 客户端保存的「目标」天气（服务端当前所在群系片的状态），供 HUD 与客户端视觉层读取。
 *
 * <p>行为基准＝源线 {@code SRC/network/ClientWeatherTargets.java}（54 行），字段与语义逐条照搬：
 * 只保存两个布尔值、显示键、类型 id 与展示强度，<b>不引用任何客户端专用类</b>
 * （无 {@code net.minecraft.client.*} import，也没有 {@code Minecraft} 引用），因此在两端都能安全加载，
 * 专用服务端校验本类不会触发客户端类加载（守卫 STR-01② 的白名单因此不变）。</p>
 *
 * <p>写入方唯一：{@link LrNetwork} 的 {@code weather_state} 接收处理器，而该处理器只在客户端被调用
 * （Fabric 侧 {@code FabricPlatformHelper.registerPlayPayload} 的 {@code if (this.client)} 分支；
 * NeoForge 侧 {@code playToClient} 的处理器只在收到客户端包时运行）。服务端路径不会写它，
 * 因此「客户端逻辑漏进 common 服务端路径」这一风险在本类上不成立：这里是纯状态容器，
 * 服务端读到的永远是默认值（全 0 / 空串），不会被当成天气来源。</p>
 *
 * <p>消费方属后续切片（本线未接线；待接点就是下面三条，本类注释即单一出处，不再另指仓外记录）：
 * HUD 与 Xaero 天气行读 {@link #isRaining()} / {@link #isThundering()} / {@link #typeKey()}
 * （源线对应 {@code SRC/client/compat/XaeroWeatherCompat.java} 里 {@code createCompilerProxy} 内部
 * 那个按 {@code ClientWeatherTargets.isRaining()} / {@code isThundering()} 选小地图天气文案的分支）；
 * 视觉层读 {@link #typeId()} / {@link #intensity()}（源线对应 {@code SRC/client/ClientWeatherVisuals.java}
 * 里 {@code updateLayers} 调 {@code resolve(...)} 时取的这两个值）。
 * 断线清空 {@link #clear()} 的调用点在源线是 {@code SRC/client/ClientWeatherHooks.java} 的
 * {@code onClientTick()} 与 {@code onLoggingOut()} 两处，
 * 本线尚无客户端钩子类与该切片的事件入口，故本轮不接（不是空实现占位）。</p>
 */
public final class ClientWeatherTargets {
    private static volatile boolean raining;
    private static volatile boolean thundering;
    private static volatile String typeKey = "";
    private static volatile String typeId = "";
    private static volatile float intensity;

    private ClientWeatherTargets() {
    }

    /** 与源线一致：{@code null} 归一成空串，避免 HUD 与视觉层每处都要判空。 */
    public static void set(boolean raining, boolean thundering, String typeKey, String typeId, float intensity) {
        ClientWeatherTargets.raining = raining;
        ClientWeatherTargets.thundering = thundering;
        ClientWeatherTargets.typeKey = typeKey == null ? "" : typeKey;
        ClientWeatherTargets.typeId = typeId == null ? "" : typeId;
        ClientWeatherTargets.intensity = intensity;
    }

    /** 断开连接时清空，避免下次进入世界的第一帧显示上一个存档的天气。 */
    public static void clear() {
        set(false, false, "", "", 0.0F);
    }

    public static boolean isRaining() {
        return raining;
    }

    public static boolean isThundering() {
        return thundering;
    }

    /** 自定义天气类型的显示键；内置类型与晴天为空串。 */
    public static String typeKey() {
        return typeKey;
    }

    /** 自定义天气类型的完整 id；内置类型与晴天为空串。 */
    public static String typeId() {
        return typeId;
    }

    /** 天气展示强度 0–1；无降水类型也可能为非零。 */
    public static float intensity() {
        return intensity;
    }
}
