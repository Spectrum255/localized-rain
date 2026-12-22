package com.spectrum255.localizedrain.storm;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * 领域层向网络层发送同步数据的出口。
 * 由网络层提供实现（本线的 {@code network/StormSyncBroadcaster}，对应源线同名类），
 * 这样 {@code StormManager}（后续切片）不需要 import 任何 payload / 网络类。
 *
 * <p><b>本线的安装位置</b>：实现已由网络层持有为单例，切片到位后直接取
 * {@code network.LrNetwork#stormSink()}（源线对应 {@code SRC/Localizedrain.java} 的 mod 构造期里那句
 * {@code StormManager.setSyncSink(new StormSyncBroadcaster())}）。这里刻意不用 {@code @link} 指向
 * {@code StormManager}：该类尚未移植到本线，链接会指向不存在的成员（台账 F-12）。</p>
 */
public interface StormSyncSink {
    void broadcast(ServerLevel level, StormSyncData data);

    void sendTo(ServerPlayer player, StormSyncData data);

    void sendHud(ServerPlayer player, StormSyncData.Hud hud);
}
