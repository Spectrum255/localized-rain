package com.spectrum255.localizedrain.platform.services;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

/**
 * payload 处理回调收到的中立上下文：只暴露「收包的是谁」和「怎么切回主线程」两件事。
 *
 * <p>为什么要这层包装（两侧取证）：
 * <ul>
 *   <li>NeoForge 26.3：{@code net.neoforged.neoforge.network.handling.IPayloadContext} 提供
 *       {@code Player player()}、{@code CompletableFuture<Void> enqueueWork(Runnable)}、
 *       {@code ICommonPacketListener listener()}、{@code PacketFlow flow()} 等
 * 取证：加载器 sources jar 里 {@code network/handling/IPayloadContext} 的接口方法声明段
 * （{@code player()}／{@code enqueueWork(Runnable)}／{@code listener()}／{@code flow()}）。
 * 其中后三个是加载器类型，不能进 common。</li>
 *   <li>Fabric：接收回调签名是 {@code ServerPlayNetworking.PlayPayloadHandler#receive(T, Context)} /
 *       {@code ClientPlayNetworking.PlayPayloadHandler}，其上下文里给的是
 *       {@code ServerPlayer}/客户端玩家与 {@code fabric-...-api} 的任务队列，
 *       与 NeoForge 的不是同一套类型。</li>
 * </ul>
 * 因此平台层只搬两个两侧都能给出、且领域代码真正需要的信息。
 */
public interface PlayPayloadContext {

    /**
     * 收包（或触发回调）的玩家。
     *
     * <p>{@link PayloadDirection#C2S} 时必然是 {@link ServerPlayer}；{@link PayloadDirection#S2C} 时
     * 是客户端玩家，返回类型只能是原版的 {@link Player}（两侧一致，且不暴露加载器类型）。
     * 需要 {@link ServerPlayer} 的调用点应当自行 {@code instanceof} 收窄，不要在这里强转。
     *
     * @return 玩家，理论上不为 null；若加载器在非常规阶段回调则可能为 null，调用方需容错
     */
    Player player();

    /**
     * 把实际处理排到该侧的主线程执行。
     *
     * <p>两侧都必须给：源线的每个 handler 第一件事就是 {@code context.enqueueWork(...)}
     * （{@code SRC/network/LocalizedrainNetwork.java} 的 {@code register(RegisterPayloadHandlersEvent)}
     * 里每个 {@code playToClient}/{@code playToServer} 处理器 lambda 的首行），NeoForge 另提供
     * {@code PayloadRegistrar#executesOn(HandlerThread)} 选择回调线程；Fabric 的回调线程由 API 决定
     * （其上下文同样提供切主线程的入口）。本方法保留「切回主线程」这一层语义，不假设调用时的线程。
     * 实现必须在「服务端」把任务交给 {@code MinecraftServer#execute}，在「客户端」交给
     * {@code Minecraft#execute}，不能因为方向是 S2C 就假定当前线程已是主线程。
     *
     * @param task 需要在主线程运行的逻辑
     */
    void executeOnMainThread(Runnable task);
}
