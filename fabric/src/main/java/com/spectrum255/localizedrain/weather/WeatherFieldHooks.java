package com.spectrum255.localizedrain.weather;

import com.spectrum255.localizedrain.Constants;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.level.ServerPlayer;

/**
 * 天气场服务的 <b>Fabric 侧接线</b>：驱动点（level tick）与玩家节流表清理（4 个玩家生命周期点）。
 * 与 {@code neoforge} 侧同名不同实现，差异只在「用哪个加载器事件」，语义一一对应：
 *
 * <table border="1">
 *   <caption>源线 NeoForge 事件 → 本线两侧对应物</caption>
 *   <tr><th>源线（{@code Localizedrain.java} 的四个玩家事件监听器）</th><th>Fabric 26.3 对应</th><th>取证</th></tr>
 *   <tr><td>{@code PlayerLoggedInEvent}</td><td>{@code ServerPlayerEvents.JOIN}</td>
 *       <td>{@code PlayerListMixin.firePlayerJoinEvent} 注入 {@code PlayerList#placeNewPlayer} RETURN</td></tr>
 *   <tr><td>{@code PlayerLoggedOutEvent}</td><td>{@code ServerPlayerEvents.LEAVE}</td>
 *       <td>同文件注入 {@code PlayerList#remove} HEAD（{@code ServerPlayConnectionEvents.DISCONNECT} 亦可，
 *           但它给的是连接处理器，语义上 {@code LEAVE} 与源线的 {@code remove} 同点，故用它）</td></tr>
 *   <tr><td>{@code PlayerRespawnEvent}</td><td>{@code ServerPlayerEvents.AFTER_RESPAWN}</td>
 *       <td>注入 {@code PlayerList#respawn(ServerPlayer, boolean, RemovalReason)} TAIL</td></tr>
 *   <tr><td>{@code PlayerChangedDimensionEvent}</td><td>{@code ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL}</td>
 *       <td>{@code ServerPlayerMixin.afterLevelChanged} 注入 {@code ServerPlayer#triggerDimensionChangeTriggers(ServerLevel)}
 *           TAIL；26.3 的 {@code ServerPlayer#teleport(TeleportTransition)} 确实会调它
 *           （取证 jar：{@code net/minecraft/server/level/ServerPlayer.java} 内
 *           {@code this.triggerDimensionChangeTriggers(oldLevel)} 位于跨维度分支），
 *           且该分支<b>复用同一个 {@code ServerPlayer} 实例</b>（不像实体那样重建），
 *           所以维度变化只能靠这个事件，不能靠 {@code AFTER_RESPAWN} 推断</td></tr>
 * </table>
 *
 * <p>{@code ServerTickEvents.END_LEVEL_TICK} 的回调签名本身就是
 * {@code onEndTick(net.minecraft.server.level.ServerLevel)}，因此 Fabric 侧不需要像 NeoForge 那样
 * 做 {@code instanceof} 收窄。驱动点与源线调用点的逐条对照就是上面那张表（差异本身登记为台账条目 FS-4）。</p>
 */
public final class WeatherFieldHooks {

    private static boolean registered;

    private WeatherFieldHooks() {
    }

    /** 由 {@code fabric} 的模组入口在 {@code onInitialize} 里调用一次。 */
    public static synchronized void register() {
        if (registered) {
            Constants.LOG.error("WeatherFieldHooks.register() 被重复调用；Fabric 接线只登记一次，忽略本次");
            return;
        }
        registered = true;

        ServerTickEvents.END_LEVEL_TICK.register(WeatherFieldService::tick);
        ServerPlayerEvents.JOIN.register(WeatherFieldHooks::forget);
        ServerPlayerEvents.LEAVE.register(WeatherFieldHooks::forget);
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> forget(newPlayer));
        ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL
                .register((player, origin, destination) -> forget(player));
        Constants.LOG.info("天气场 Fabric 接线完成：END_LEVEL_TICK 驱动 + 4 个玩家生命周期清理");
    }

    private static void forget(ServerPlayer player) {
        if (player != null) {
            WeatherFieldService.forget(player.getUUID());
        }
    }
}
