package com.spectrum255.localizedrain.storm;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** Reads terrain only from chunks that are already loaded. */
public final class TerrainHeightCache {
    public static final int UNKNOWN = Integer.MIN_VALUE;
    private static final int MAX_ENTRIES = 8192;
    private static final long TTL_TICKS = 200L;

    private record Entry(int height, long sampledAt) {}

    private final LinkedHashMap<Long, Entry> entries = new LinkedHashMap<>(256, 0.75F, true) {
        @Override
        protected boolean removeEldestEntry(java.util.Map.Entry<Long, TerrainHeightCache.Entry> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    public int get(ServerLevel level, int quartX, int quartZ) {
        long key = ((long) quartX << 32) ^ (quartZ & 0xFFFFFFFFL);
        long now = level.getGameTime();
        Entry cached = this.entries.get(key);
        if (cached != null && now >= cached.sampledAt() && now - cached.sampledAt() < TTL_TICKS) {
            return cached.height();
        }

        int blockX = quartX << 2;
        int blockZ = quartZ << 2;
        LevelChunk chunk = level.getChunkSource().getChunkNow(blockX >> 4, blockZ >> 4);
        if (chunk == null) {
            return UNKNOWN;
        }

        int height = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX & 15, blockZ & 15);
        this.entries.put(key, new Entry(height, now));
        return height;
    }

    public void clear() {
        this.entries.clear();
    }
}
