package com.spectrum255.localizedrain.network;

import com.spectrum255.localizedrain.Constants;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * 服务端 → 客户端：天气片增量。
 *
 * <p>sweep 结算后对每个玩家推送（无需开图）：{@code updates} 是新增/变化的片，{@code removals}
 * 是转晴/消失的列 key。客户端按列 key 永久累积，开图只是渲染累积结果。逐项数量都有上限，
 * 解码端校验，避免损坏/恶意数据包把客户端内存打满。</p>
 */
public record WeatherMapDeltaPayload(long gameTime, List<WeatherMapPayload.PatchView> updates,
                                     List<Long> removals) implements CustomPacketPayload {
    public static final Type<WeatherMapDeltaPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(Constants.MOD_ID, "weather_map_delta"));

    /** 单个增量包最多的更新片数量。 */
    public static final int MAX_DELTA_UPDATES = 4096;
    /** 单个增量包最多的删除列数量。 */
    public static final int MAX_DELTA_REMOVALS = 4096;

    public static final StreamCodec<RegistryFriendlyByteBuf, WeatherMapDeltaPayload> STREAM_CODEC =
            StreamCodec.of(WeatherMapDeltaPayload::encode, WeatherMapDeltaPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, WeatherMapDeltaPayload payload) {
        buf.writeLong(payload.gameTime());

        int updateCount = Math.min(payload.updates().size(), MAX_DELTA_UPDATES);
        buf.writeVarInt(updateCount);
        for (int index = 0; index < updateCount; index++) {
            WeatherMapPayload.writePatch(buf, payload.updates().get(index));
        }

        int removalCount = Math.min(payload.removals().size(), MAX_DELTA_REMOVALS);
        buf.writeVarInt(removalCount);
        for (int index = 0; index < removalCount; index++) {
            buf.writeLong(payload.removals().get(index));
        }
    }

    private static WeatherMapDeltaPayload decode(RegistryFriendlyByteBuf buf) {
        long gameTime = buf.readLong();

        int updateCount = WeatherMapPayload.readCount(buf, MAX_DELTA_UPDATES, "delta update");
        List<WeatherMapPayload.PatchView> updates = new ArrayList<>(Math.min(updateCount, 128));
        for (int index = 0; index < updateCount; index++) {
            updates.add(WeatherMapPayload.readPatch(buf));
        }

        int removalCount = WeatherMapPayload.readCount(buf, MAX_DELTA_REMOVALS, "delta removal");
        List<Long> removals = new ArrayList<>(Math.min(removalCount, 128));
        for (int index = 0; index < removalCount; index++) {
            removals.add(buf.readLong());
        }
        return new WeatherMapDeltaPayload(gameTime, List.copyOf(updates), List.copyOf(removals));
    }

    @Override
    public Type<WeatherMapDeltaPayload> type() {
        return TYPE;
    }
}