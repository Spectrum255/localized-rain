package com.spectrum255.localizedrain.api;

import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;

/** 维度风档案注册表；目录为 {@code data/<ns>/localizedrain/dimension_wind/<id>.json}。 */
public final class DimensionWindProfiles {
    public static final ResourceKey<Registry<DimensionWindProfile>> REGISTRY_KEY =
            ResourceKey.createRegistryKey(DimensionWindProfile.REGISTRY_PATH);
    private static volatile Registry<DimensionWindProfile> localRegistryMirror;

    private DimensionWindProfiles() {}

    public static void setLocalRegistryMirror(Registry<DimensionWindProfile> registry) {
        localRegistryMirror = registry;
    }

    public static void clearLocalRegistryMirror() {
        localRegistryMirror = null;
    }

    public static Registry<DimensionWindProfile> registry(Level level) {
        Registry<DimensionWindProfile> mirror = localRegistryMirror;
        if (mirror != null) return mirror;
        return level == null ? null : level.registryAccess().lookup(REGISTRY_KEY).orElse(null);
    }

    public static boolean contains(Level level, Identifier id) {
        Registry<DimensionWindProfile> registry = registry(level);
        return registry != null && registry.containsKey(id);
    }
}
