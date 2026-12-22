package com.spectrum255.localizedrain.weather;

import com.spectrum255.localizedrain.Constants;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/**
 * 天气场服务的 <b>NeoForge 侧接线</b>：驱动点（level tick）与玩家节流表清理（4 个玩家事件）。
 *
 * <p>为什么这两件事必须落在加载器模块而不是 {@code common}：本线的平台抽象
 * （{@code platform/services/IPlatformHelper}）目前<b>没有 level-tick 与玩家事件入口</b>
 * （只有 chunk 装载、level 卸载、服务端起止、数据包同步、标签重载、配置重载、命令与数据包注册），
 * 而 {@code platform/**} 属平台构建席，我不改它。所以加载器差异被限制在本文件内，
 * {@code common} 的 {@link WeatherFieldService} 保持加载器无关。</p>
 *
 * <p><b>驱动点与源线的差异（台账 FS-4）</b>：源线的调用点在
 * {@code weather/WeatherManager.java} 的 {@code tick(level)} 内部，
 * 由 mixin 注入 {@code advanceWeatherCycle} HEAD 驱动）。本线没有 {@code WeatherManager}，
 * 先用 {@code LevelTickEvent.Post} 顶上：它每维度每 tick 触发一次，且发生在该维度本 tick 的天气/覆盖更新
 * <b>之后</b>，所以推给客户端的场不会比源线旧。{@code WeatherManager} 片落地后应当在其 tick 内直调
 * {@link WeatherFieldService#tick}，并删掉这里的事件驱动（重复调用不会双发：每玩家节流表会吞掉第二次，
 * 只是白跑一遍循环）。</p>
 *
 * <p>{@code LevelTickEvent} 在<b>逻辑客户端也会触发</b>（{@code ClientLevel}），因此必须用
 * {@code instanceof ServerLevel} 收窄，不能只判环境——专用服务端上这一步是 no-op，
 * 联机服务端上它保证不会有客户端代码被牵进来。</p>
 */
public final class WeatherFieldHooks {

    private static boolean registered;

    private WeatherFieldHooks() {
    }

    /** 由 {@code neoforge} 的模组入口在构造期调用一次。 */
    public static synchronized void register() {
        if (registered) {
            Constants.LOG.error("WeatherFieldHooks.register() 被重复调用；NeoForge 接线只登记一次，忽略本次");
            return;
        }
        registered = true;

        // GAME 总线事件随时可订阅（不需要 mod 构造窗口），与 NeoForgePlatformHelper 的用法一致。
        NeoForge.EVENT_BUS.addListener(WeatherFieldHooks::onLevelTickPost);
        // 源线四个玩家事件都走同一个 forget（源线 Localizedrain.java 的四个监听器 → 同一个私有 forget 方法）。
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> forget(event));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent event) -> forget(event));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerRespawnEvent event) -> forget(event));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> forget(event));
        Constants.LOG.info("天气场 NeoForge 接线完成：LevelTickEvent.Post 驱动 + 4 个玩家事件清理");
    }

    private static void onLevelTickPost(LevelTickEvent.Post event) {
        if (event.getLevel() instanceof ServerLevel level) {
            WeatherFieldService.tick(level);
        }
    }

    private static void forget(PlayerEvent event) {
        if (event.getEntity() != null) {
            WeatherFieldService.forget(event.getEntity().getUUID());
        }
    }
}
