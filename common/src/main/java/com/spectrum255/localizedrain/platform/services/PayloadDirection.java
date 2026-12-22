package com.spectrum255.localizedrain.platform.services;

/**
 * 游戏内播放阶段 payload 的方向（以服务端为参照）。
 *
 * <p>两侧取证（本机依赖，非推断）：
 * <ul>
 *   <li>NeoForge 26.3.0.119：{@code PayloadRegistrar#playToClient(Type, StreamCodec, IPayloadHandler)}
 *       与 {@code playToServer(...)}（{@code neoforge-26.3.0.119-sources.jar} 内
 * 取证：加载器 sources jar 里 {@code network/registration/PayloadRegistrar} 的
 * {@code playToClient(...)} 与 {@code playToServer(...)} 两个方法声明）。</li>
 *   <li>Fabric（fabric-networking-api-v1 6.4.6+4db312d15d）：
 *       {@code PayloadTypeRegistry.clientboundPlay()} 与 {@code serverboundPlay()}，
 *       接收侧分别是 {@code ClientPlayNetworking} 与 {@code ServerPlayNetworking}
 *       （{@code javap} 于缓存 jar）。注意 {@code playC2S()/playS2C()} 这组旧名在 26.3 的
 *       Fabric API 里已不存在。</li>
 * </ul>
 *
 * <p>26.3 原版不再有 {@code net.minecraft.core.Direction} 之外的「网络方向」枚举，方向改由
 * {@code net.minecraft.network.protocol.PacketFlow} 表达，但那是原版类型且语义是连接流向，
 * 与本枚举的「谁注册接收端」并不完全重合，故这里保留一个只有两个常量的平台层方向口径。
 */
public enum PayloadDirection {

    /** 服务端发送、客户端接收：NeoForge {@code playToClient}，Fabric {@code clientboundPlay()}。 */
    S2C,

    /** 客户端发送、服务端接收：NeoForge {@code playToServer}，Fabric {@code serverboundPlay()}。 */
    C2S
}
