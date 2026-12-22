package com.spectrum255.localizedrain.network;

import com.spectrum255.localizedrain.Constants;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

/**
 * 服务端 → 客户端：天气地图快照。
 *
 * <p>只在玩家打开天气地图（{@code WeatherMapScreen}）时按请求发送，10 tick 一次；
 * 片数量与风暴数量都有上限，解码端逐项校验，避免损坏/恶意数据包把客户端内存打满。</p>
 */
public record WeatherMapPayload(long gameTime, int radius, float windX, float windZ,
                                List<PatchView> patches, List<StormView> storms,
                                List<ForecastView> forecast) implements CustomPacketPayload {
    public static final Type<WeatherMapPayload> TYPE =
            new Type<>(Identifier.fromNamespaceAndPath(Constants.MOD_ID, "weather_map"));

    /** 一次快照最多的片区数量。2.8.7 起方形枚举：半边 256 满覆盖 = 129² ≈ 16.6k 列，上限须容下整方形。 */
    public static final int MAX_PATCHES = 20480;
    /** 一次快照最多的风暴数量。 */
    public static final int MAX_STORMS = 64;
    /** 预报最多步数。 */
    public static final int MAX_FORECAST = 8;
    /** 地图半径下限/上限（方块）。 */
    public static final int MIN_RADIUS = 64;
    public static final int MAX_RADIUS = 1024;

    /** 一个 16×16 群系片：packedCenter 是片中心（y 取该竖直段的起始高度）的 BlockPos.long 编码。 */
    public record PatchView(long packedCenter, Identifier typeId, float rain, float thunder,
                            int rainTicksLeft, int thunderTicksLeft, boolean forced, boolean locked) {
        public PatchView {
            rain = finite(rain);
            thunder = finite(thunder);
            // -1 表示强制天气无到期时间；更小的损坏值也收敛到 -1，不能变成 0 秒倒计时。
            rainTicksLeft = Math.max(-1, rainTicksLeft);
            thunderTicksLeft = Math.max(-1, thunderTicksLeft);
        }

        public int x() {
            return BlockPos.getX(this.packedCenter);
        }

        public int z() {
            return BlockPos.getZ(this.packedCenter);
        }
    }

    /** 列 key（quartX/quartZ）：客户端永久累积与增量删除都按它定位，忽略竖直段高度。 */
    public static long columnKey(int quartX, int quartZ) {
        return ((long) quartX << 32) | (quartZ & 0xFFFFFFFFL);
    }

    /** 从 PatchView 中心（quart*4+2）反推列 key。 */
    public static long columnKey(PatchView patch) {
        return columnKey((patch.x() - 2) / 4, (patch.z() - 2) / 4);
    }

    /** PatchView 单项编码；快照与增量包共用。 */
    public static void writePatch(RegistryFriendlyByteBuf buf, PatchView patch) {
        buf.writeLong(patch.packedCenter());
        buf.writeIdentifier(safe(patch.typeId()));
        buf.writeFloat(Mth.clamp(finite(patch.rain()), 0.0F, 1.0F));
        buf.writeFloat(Mth.clamp(finite(patch.thunder()), 0.0F, 1.0F));
        buf.writeVarInt(patch.rainTicksLeft());
        buf.writeVarInt(patch.thunderTicksLeft());
        buf.writeBoolean(patch.forced());
        buf.writeBoolean(patch.locked());
    }

    /** PatchView 单项解码；快照与增量包共用。 */
    public static PatchView readPatch(RegistryFriendlyByteBuf buf) {
        return new PatchView(buf.readLong(), buf.readIdentifier(), buf.readFloat(),
                buf.readFloat(), buf.readVarInt(), buf.readVarInt(), buf.readBoolean(), buf.readBoolean());
    }

    /** 一个风暴快照：客户端只用于画圆与列表，不做逻辑运算。 */
    public record StormView(UUID id, double x, double z, double velocityX, double velocityZ, double radius,
                            Identifier typeId, float rain, float thunder,
                            int stageIndex, int stageCount) {
        public StormView {
            x = finite(x);
            z = finite(z);
            velocityX = finite(velocityX);
            velocityZ = finite(velocityZ);
            radius = Mth.clamp(finite(radius), 1.0D, 4096.0D);
            rain = Mth.clamp(finite(rain), 0.0F, 1.0F);
            thunder = Mth.clamp(finite(thunder), 0.0F, 1.0F);
            stageCount = Math.max(1, stageCount);
            stageIndex = Mth.clamp(stageIndex, 0, stageCount - 1);
        }
    }

    /** 预报一步：inTicks 后变成 typeId（强度为该类型目标雨量）。 */
    public record ForecastView(int inTicks, Identifier typeId, float intensity) {
        public ForecastView {
            inTicks = Math.max(0, inTicks);
            intensity = Mth.clamp(finite(intensity), 0.0F, 1.0F);
        }
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, WeatherMapPayload> STREAM_CODEC = StreamCodec.of(
            WeatherMapPayload::encode, WeatherMapPayload::decode);

    private static void encode(RegistryFriendlyByteBuf buf, WeatherMapPayload payload) {
        buf.writeLong(payload.gameTime());
        // 写侧也夹紧/截断：decode 的上限校验只能防对端，防不了本端构造出的越界载荷
        buf.writeVarInt(Mth.clamp(payload.radius(), MIN_RADIUS, MAX_RADIUS));
        buf.writeFloat(finite(payload.windX()));
        buf.writeFloat(finite(payload.windZ()));

        int patchCount = Math.min(payload.patches().size(), MAX_PATCHES);
        buf.writeVarInt(patchCount);
        for (int index = 0; index < patchCount; index++) {
            writePatch(buf, payload.patches().get(index));
        }

        int stormCount = Math.min(payload.storms().size(), MAX_STORMS);
        buf.writeVarInt(stormCount);
        for (int index = 0; index < stormCount; index++) {
            StormView storm = payload.storms().get(index);
            buf.writeUUID(storm.id());
            buf.writeDouble(finite(storm.x()));
            buf.writeDouble(finite(storm.z()));
            buf.writeDouble(clampVelocity(finite(storm.velocityX())));
            buf.writeDouble(clampVelocity(finite(storm.velocityZ())));
            buf.writeDouble(Math.max(0.0D, finite(storm.radius())));
            buf.writeIdentifier(safe(storm.typeId()));
            buf.writeFloat(Mth.clamp(finite(storm.rain()), 0.0F, 1.0F));
            buf.writeFloat(Mth.clamp(finite(storm.thunder()), 0.0F, 1.0F));
            buf.writeVarInt(Math.max(0, storm.stageIndex()));
            buf.writeVarInt(Math.max(1, storm.stageCount()));
        }

        int forecastCount = Math.min(payload.forecast().size(), MAX_FORECAST);
        buf.writeVarInt(forecastCount);
        for (int index = 0; index < forecastCount; index++) {
            ForecastView step = payload.forecast().get(index);
            buf.writeVarInt(Math.max(0, step.inTicks()));
            buf.writeIdentifier(safe(step.typeId()));
            buf.writeFloat(Mth.clamp(finite(step.intensity()), 0.0F, 1.0F));
        }
    }

    private static WeatherMapPayload decode(RegistryFriendlyByteBuf buf) {
        long gameTime = buf.readLong();
        int radius = Mth.clamp(buf.readVarInt(), MIN_RADIUS, MAX_RADIUS);
        float windX = finite(buf.readFloat());
        float windZ = finite(buf.readFloat());

        int patchCount = readCount(buf, MAX_PATCHES, "patch");
        List<PatchView> patches = new ArrayList<>(Math.min(patchCount, 128));
        for (int index = 0; index < patchCount; index++) {
            patches.add(readPatch(buf));
        }

        int stormCount = readCount(buf, MAX_STORMS, "storm");
        List<StormView> storms = new ArrayList<>(Math.min(stormCount, 16));
        for (int index = 0; index < stormCount; index++) {
            storms.add(new StormView(buf.readUUID(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readDouble(), buf.readDouble(), buf.readIdentifier(), buf.readFloat(),
                    buf.readFloat(), buf.readVarInt(), buf.readVarInt()));
        }

        int forecastCount = readCount(buf, MAX_FORECAST, "forecast");
        List<ForecastView> forecast = new ArrayList<>(forecastCount);
        for (int index = 0; index < forecastCount; index++) {
            forecast.add(new ForecastView(buf.readVarInt(), buf.readIdentifier(), buf.readFloat()));
        }
        return new WeatherMapPayload(gameTime, radius, windX, windZ, List.copyOf(patches),
                List.copyOf(storms), List.copyOf(forecast));
    }

    static int readCount(RegistryFriendlyByteBuf buf, int max, String what) {
        int count = buf.readVarInt();
        if (count < 0 || count > max) {
            throw new io.netty.handler.codec.DecoderException(what + " count out of range: " + count);
        }
        return count;
    }

    private static double finite(double value) {
        return Double.isFinite(value) ? value : 0.0D;
    }

    private static float finite(float value) {
        return Float.isFinite(value) ? value : 0.0F;
    }

    /** 空类型 id 兜底成 clear，避免 writeIdentifier 抛 NPE。 */
    private static Identifier safe(Identifier id) {
        return id != null ? id : Identifier.withDefaultNamespace("clear");
    }

    /** 与 StormObject 的 10 格/tick 上限一致（StormObject 是包内可见，不能直接引用）。 */
    private static double clampVelocity(double value) {
        return Double.isFinite(value) ? Mth.clamp(value, -10.0D, 10.0D) : 0.0D;
    }

    @Override
    public Type<WeatherMapPayload> type() {
        return TYPE;
    }
}
