package com.spectrum255.localizedrain.network;

import com.spectrum255.localizedrain.Constants;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

import java.util.List;

/**
 * 片模式天气场快照（S2C）。服务端把玩家周围一块 4×4 方块分辨率的方块场压成
 * 调色板 + 行程长度编码（RLE）发给客户端，客户端据此决定哪些地方该下雨/下雪、
 * 以及天气区的边界在哪里，用于「从天气区外看雨幕」和逐格粒子过滤。
 *
 * <p>格子为 4 方块（群系数据原生 quart 分辨率）。{@code palette} 存去重后的格子，
 * {@code runs} 是 (重复次数, 调色板下标) 的字节对序列，顺序为 z 行优先、行内 x 递增。
 * 协议号在本线只有一个来源：{@link com.spectrum255.localizedrain.platform.network.LrNetworkProtocol#PLAY_PROTOCOL}
 * （D3：本线从 {@code "1"} 起算，不承接源线的 {@code "11"}/{@code "13"} 编号历史，故此处不写具体数字）。
 * 对端不认识该通道时不会收到本包（{@link LrNetwork#canSend} 守卫）。</p>
 */
public record WeatherFieldPayload(long gameTime, int originX, int originZ, int sampleY, int cellSize,
                                  int cellsWide, int cellsHigh, List<Cell> palette, byte[] runs,
                                  boolean partial) implements CustomPacketPayload {
    public static final int MAX_CELLS = 64 * 64;
    public static final int MAX_PALETTE = 32;
    public static final int MAX_RUN_BYTES = 8192;
    public static final int MAX_TEXT = 128;

    public static final CustomPacketPayload.Type<WeatherFieldPayload> TYPE =
            new CustomPacketPayload.Type<>(Identifier.fromNamespaceAndPath(Constants.MOD_ID, "weather_field"));

    public static final StreamCodec<FriendlyByteBuf, WeatherFieldPayload> STREAM_CODEC =
            StreamCodec.of(WeatherFieldPayload::encode, WeatherFieldPayload::decode);

    @Override
    public CustomPacketPayload.Type<WeatherFieldPayload> type() {
        return TYPE;
    }

    /** 一个去重后的格子：天气类型、雨/雷强度（0–255）与是否强制。 */
    public record Cell(Identifier typeId, int rain, int thunder, boolean forced) {
        public float rainLevel() {
            return this.rain / 255.0F;
        }

        public float thunderLevel() {
            return this.thunder / 255.0F;
        }

        public boolean precipitates() {
            return this.rain >= 13;     // 约 0.05，低于它连雨丝都看不出来
        }
    }

    public int cellCount() {
        return this.cellsWide * this.cellsHigh;
    }

    public boolean contains(int cellX, int cellZ) {
        return cellX >= this.originX && cellX < this.originX + this.cellsWide
                && cellZ >= this.originZ && cellZ < this.originZ + this.cellsHigh;
    }

    private static void encode(FriendlyByteBuf buffer, WeatherFieldPayload payload) {
        buffer.writeLong(payload.gameTime);
        buffer.writeVarInt(payload.originX);
        buffer.writeVarInt(payload.originZ);
        buffer.writeVarInt(payload.sampleY);
        buffer.writeVarInt(payload.cellSize);
        buffer.writeVarInt(payload.cellsWide);
        buffer.writeVarInt(payload.cellsHigh);
        buffer.writeBoolean(payload.partial);
        buffer.writeVarInt(payload.palette.size());
        for (Cell cell : payload.palette) {
            buffer.writeUtf(cell.typeId().toString(), MAX_TEXT);
            buffer.writeByte(cell.rain());
            buffer.writeByte(cell.thunder());
            buffer.writeBoolean(cell.forced());
        }
        buffer.writeVarInt(payload.runs.length);
        buffer.writeBytes(payload.runs);
    }

    private static WeatherFieldPayload decode(FriendlyByteBuf buffer) {
        long gameTime = buffer.readLong();
        int originX = buffer.readVarInt();
        int originZ = buffer.readVarInt();
        int sampleY = buffer.readVarInt();
        int cellSize = buffer.readVarInt();
        int cellsWide = buffer.readVarInt();
        int cellsHigh = buffer.readVarInt();
        boolean partial = buffer.readBoolean();
        if (cellSize < 1 || cellSize > 16) {
            throw new DecoderException("weather field cell size out of range: " + cellSize);
        }
        if (cellsWide < 1 || cellsHigh < 1 || cellsWide > 64 || cellsHigh > 64
                || cellsWide * cellsHigh > MAX_CELLS) {
            throw new DecoderException("weather field dimensions out of range: " + cellsWide + "x" + cellsHigh);
        }
        int paletteSize = buffer.readVarInt();
        if (paletteSize < 1 || paletteSize > MAX_PALETTE) {
            throw new DecoderException("weather field palette size out of range: " + paletteSize);
        }
        java.util.List<Cell> palette = new java.util.ArrayList<>(paletteSize);
        for (int i = 0; i < paletteSize; i++) {
            Identifier typeId = Identifier.tryParse(buffer.readUtf(MAX_TEXT));
            if (typeId == null) {
                throw new DecoderException("weather field palette contains an invalid type id");
            }
            int rain = buffer.readUnsignedByte();
            int thunder = buffer.readUnsignedByte();
            boolean forced = buffer.readBoolean();
            palette.add(new Cell(typeId, rain, thunder, forced));
        }
        int runLength = buffer.readVarInt();
        if (runLength < 2 || runLength > MAX_RUN_BYTES || (runLength & 1) != 0) {
            throw new DecoderException("weather field run length out of range: " + runLength);
        }
        byte[] runs = new byte[runLength];
        buffer.readBytes(runs);
        int expected = cellsWide * cellsHigh;
        if (decodedCount(runs) != expected) {
            throw new DecoderException("weather field cell count mismatch");
        }
        for (int i = 1; i < runs.length; i += 2) {
            int paletteIndex = runs[i] & 0xFF;
            if (paletteIndex >= paletteSize) {
                throw new DecoderException("weather field palette index out of range: " + paletteIndex);
            }
        }
        return new WeatherFieldPayload(gameTime, originX, originZ, sampleY, cellSize,
                cellsWide, cellsHigh, java.util.List.copyOf(palette), runs, partial);
    }

    /** 把逐格调色板下标压成 (次数, 下标) 字节对。 */
    public static byte[] encodeRuns(byte[] indices) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(indices.length);
        int i = 0;
        while (i < indices.length) {
            byte value = indices[i];
            int run = 1;
            while (i + run < indices.length && indices[i + run] == value && run < 255) {
                run++;
            }
            out.write(run);
            out.write(value);
            i += run;
        }
        return out.toByteArray();
    }

    public static byte[] decodeRuns(byte[] runs, int expected) {
        if (runs.length < 2 || (runs.length & 1) != 0 || decodedCount(runs) != expected) {
            throw new DecoderException("weather field run data is corrupt");
        }
        byte[] cells = new byte[expected];
        int cursor = 0;
        for (int i = 0; i < runs.length; i += 2) {
            int run = runs[i] & 0xFF;
            byte value = runs[i + 1];
            if (run == 0 || cursor + run > expected) {
                throw new DecoderException("weather field run data is corrupt");
            }
            java.util.Arrays.fill(cells, cursor, cursor + run, value);
            cursor += run;
        }
        return cells;
    }

    private static int decodedCount(byte[] runs) {
        int total = 0;
        for (int i = 0; i < runs.length; i += 2) {
            total += runs[i] & 0xFF;
        }
        return total;
    }
}
