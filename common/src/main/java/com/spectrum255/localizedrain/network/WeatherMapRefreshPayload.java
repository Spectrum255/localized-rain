package com.spectrum255.localizedrain.network;

import com.spectrum255.localizedrain.Constants;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * 客户端 → 服务端：区块加载触发的云图按需刷新（空包）。
 *
 * <p>与开图请求（{@link WeatherMapRequestPayload}，回整份快照）不同：客户端加载新区块时发送本包，
 * 服务端基于这些列的当前天气状态立刻回一份<b>增量</b>（{@link WeatherMapDeltaPayload}，复用逐玩家
 * sentHash），与 sweep 周期推送互补，提升跑图时云图更新的即时性。服务端独立限流。</p>
 */
public record WeatherMapRefreshPayload() implements CustomPacketPayload {
    public static final WeatherMapRefreshPayload INSTANCE = new WeatherMapRefreshPayload();

    public static final Type<WeatherMapRefreshPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(Constants.MOD_ID, "weather_map_refresh"));

    public static final StreamCodec<RegistryFriendlyByteBuf, WeatherMapRefreshPayload> STREAM_CODEC =
            StreamCodec.unit(INSTANCE);

    @Override
    public Type<WeatherMapRefreshPayload> type() {
        return TYPE;
    }
}