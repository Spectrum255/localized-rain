package com.spectrum255.localizedrain.api;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Locale;
import net.minecraft.resources.Identifier;
import net.minecraft.util.StringRepresentable;

/** 数据包定义的维度风解析档案；只影响采样，不写入背景风 NBT。 */
public record DimensionWindProfile(List<DimensionSelector> dimensions, int priority, Model model,
                                   Background background, Climate climate, boolean seaLand,
                                   ThermalCycle thermalCycle, Terrain terrain, Height height,
                                   double spatialScale) {
    public static final Identifier REGISTRY_PATH = Identifier.fromNamespaceAndPath("localizedrain", "dimension_wind");

    public enum Model implements StringRepresentable {
        RANDOM, BACKGROUND, CLIMATE, BLENDED, INHERIT;
        public static final Codec<Model> CODEC = enumCodec(Model.class);
        @Override public String getSerializedName() { return name().toLowerCase(Locale.ROOT); }
    }

    public enum ThermalCycle implements StringRepresentable {
        NONE, DAY;
        public static final Codec<ThermalCycle> CODEC = enumCodec(ThermalCycle.class);
        @Override public String getSerializedName() { return name().toLowerCase(Locale.ROOT); }
    }

    public DimensionWindProfile {
        if (dimensions == null || dimensions.isEmpty() || dimensions.size() > 64
                || dimensions.stream().anyMatch(s -> s == null || s.kind() == DimensionSelector.Kind.INVALID)) {
            throw new IllegalArgumentException("dimensions must contain 1..64 valid selectors");
        }
        dimensions = List.copyOf(dimensions);
        priority = Math.max(-1000, Math.min(1000, priority));
        model = model == null ? Model.INHERIT : model;
        background = background == null ? Background.DEFAULT : background;
        climate = climate == null ? Climate.DEFAULT : climate;
        terrain = terrain == null ? Terrain.DEFAULT : terrain;
        height = height == null ? Height.DEFAULT : height;
        spatialScale = Double.isFinite(spatialScale) ? Math.max(0.01D, Math.min(1024.0D, spatialScale)) : 1.0D;
    }

    public static final Codec<DimensionWindProfile> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            DimensionSelector.CODEC.listOf(1, 64).fieldOf("dimensions").forGetter(DimensionWindProfile::dimensions),
            Codec.intRange(-1000, 1000).optionalFieldOf("priority", 0).forGetter(DimensionWindProfile::priority),
            Model.CODEC.optionalFieldOf("model", Model.INHERIT).forGetter(DimensionWindProfile::model),
            Background.CODEC.optionalFieldOf("background", Background.DEFAULT).forGetter(DimensionWindProfile::background),
            Climate.CODEC.optionalFieldOf("climate", Climate.DEFAULT).forGetter(DimensionWindProfile::climate),
            Codec.BOOL.optionalFieldOf("sea_land", false).forGetter(DimensionWindProfile::seaLand),
            ThermalCycle.CODEC.optionalFieldOf("thermal_cycle", ThermalCycle.NONE).forGetter(DimensionWindProfile::thermalCycle),
            Terrain.CODEC.optionalFieldOf("terrain", Terrain.DEFAULT).forGetter(DimensionWindProfile::terrain),
            Height.CODEC.optionalFieldOf("height", Height.DEFAULT).forGetter(DimensionWindProfile::height),
            finiteRange("spatial_scale", 0.01D, 1024.0D).optionalFieldOf("spatial_scale", 1.0D)
                    .forGetter(DimensionWindProfile::spatialScale)
    ).apply(instance, DimensionWindProfile::new));

    public record Background(double speedScale, double directionOffsetDegrees) {
        public static final Background DEFAULT = new Background(1.0D, 0.0D);
        public static final Codec<Background> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                finiteRange("speed_scale", 0.0D, 16.0D).optionalFieldOf("speed_scale", 1.0D).forGetter(Background::speedScale),
                finiteRange("direction_offset_degrees", -3600.0D, 3600.0D).optionalFieldOf("direction_offset_degrees", 0.0D)
                        .forGetter(Background::directionOffsetDegrees)
        ).apply(instance, Background::new));
        public Background {
            speedScale = finite(speedScale, 1.0D, 0.0D, 16.0D);
            directionOffsetDegrees = finite(directionOffsetDegrees, 0.0D, -3600.0D, 3600.0D);
        }
    }

    public record Climate(double weight, double temperatureWeight, double humidityWeight,
                          double noiseAmplitude, double noiseScale, double noisePeriodTicks) {
        public static final Climate DEFAULT = new Climate(0.65D, 1.0D, 0.5D, 0.25D, 512.0D, 4800.0D);
        public static final Codec<Climate> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                finiteRange("weight", 0.0D, 1.0D).optionalFieldOf("weight", 0.65D).forGetter(Climate::weight),
                finiteRange("temperature_weight", 0.0D, 4.0D).optionalFieldOf("temperature_weight", 1.0D).forGetter(Climate::temperatureWeight),
                finiteRange("humidity_weight", 0.0D, 4.0D).optionalFieldOf("humidity_weight", 0.5D).forGetter(Climate::humidityWeight),
                finiteRange("noise_amplitude", 0.0D, 2.0D).optionalFieldOf("noise_amplitude", 0.25D).forGetter(Climate::noiseAmplitude),
                finiteRange("noise_scale", 64.0D, 8192.0D).optionalFieldOf("noise_scale", 512.0D).forGetter(Climate::noiseScale),
                finiteRange("noise_period_ticks", 200.0D, 240000.0D).optionalFieldOf("noise_period_ticks", 4800.0D)
                        .forGetter(Climate::noisePeriodTicks)
        ).apply(instance, Climate::new));
        public Climate {
            weight = finite(weight, 0.65D, 0.0D, 1.0D);
            temperatureWeight = finite(temperatureWeight, 1.0D, 0.0D, 4.0D);
            humidityWeight = finite(humidityWeight, 0.5D, 0.0D, 4.0D);
            noiseAmplitude = finite(noiseAmplitude, 0.25D, 0.0D, 2.0D);
            noiseScale = finite(noiseScale, 512.0D, 64.0D, 8192.0D);
            noisePeriodTicks = finite(noisePeriodTicks, 4800.0D, 200.0D, 240000.0D);
        }
    }

    public record Terrain(boolean enabled, double amplitude, double heightScale, double maxAnomaly,
                          double phaseOffsetTicks, double staticWeight) {
        public static final Terrain DEFAULT = new Terrain(false, 0.10D, 64.0D, 2.0D, 1000.0D, 0.0D);
        public static final Codec<Terrain> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.BOOL.optionalFieldOf("enabled", false).forGetter(Terrain::enabled),
                finiteRange("amplitude", 0.0D, 1.0D).optionalFieldOf("amplitude", 0.10D).forGetter(Terrain::amplitude),
                finiteRange("height_scale", 8.0D, 512.0D).optionalFieldOf("height_scale", 64.0D).forGetter(Terrain::heightScale),
                finiteRange("max_anomaly", 0.0D, 8.0D).optionalFieldOf("max_anomaly", 2.0D).forGetter(Terrain::maxAnomaly),
                finiteRange("phase_offset_ticks", 0.0D, 12000.0D).optionalFieldOf("phase_offset_ticks", 1000.0D)
                        .forGetter(Terrain::phaseOffsetTicks),
                finiteRange("static_weight", -1.0D, 1.0D).optionalFieldOf("static_weight", 0.0D).forGetter(Terrain::staticWeight)
        ).apply(instance, Terrain::new));
        public Terrain {
            amplitude = finite(amplitude, 0.10D, 0.0D, 1.0D);
            heightScale = finite(heightScale, 64.0D, 8.0D, 512.0D);
            maxAnomaly = finite(maxAnomaly, 2.0D, 0.0D, 8.0D);
            phaseOffsetTicks = finite(phaseOffsetTicks, 1000.0D, 0.0D, 12000.0D);
            staticWeight = finite(staticWeight, 0.0D, -1.0D, 1.0D);
        }
    }

    public record Height(boolean enabled, double referenceY, double scale, double windX, double windZ,
                         double boundaryFade) {
        public static final Height DEFAULT = new Height(false, 64.0D, 64.0D, 0.0D, 0.0D, 32.0D);
        public static final Codec<Height> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.BOOL.optionalFieldOf("enabled", false).forGetter(Height::enabled),
                finiteRange("reference_y", -2032.0D, 2032.0D).optionalFieldOf("reference_y", 64.0D).forGetter(Height::referenceY),
                finiteRange("scale", 1.0D, 1024.0D).optionalFieldOf("scale", 64.0D).forGetter(Height::scale),
                finiteRange("wind_x", -10.0D, 10.0D).optionalFieldOf("wind_x", 0.0D).forGetter(Height::windX),
                finiteRange("wind_z", -10.0D, 10.0D).optionalFieldOf("wind_z", 0.0D).forGetter(Height::windZ),
                finiteRange("boundary_fade", 0.0D, 256.0D).optionalFieldOf("boundary_fade", 32.0D).forGetter(Height::boundaryFade)
        ).apply(instance, Height::new));
        public Height {
            referenceY = finite(referenceY, 64.0D, -2032.0D, 2032.0D);
            scale = finite(scale, 64.0D, 1.0D, 1024.0D);
            windX = finite(windX, 0.0D, -10.0D, 10.0D);
            windZ = finite(windZ, 0.0D, -10.0D, 10.0D);
            boundaryFade = finite(boundaryFade, 32.0D, 0.0D, 256.0D);
        }
    }

    private static <E extends Enum<E>> Codec<E> enumCodec(Class<E> type) {
        return Codec.STRING.comapFlatMap(text -> {
            try { return DataResult.success(Enum.valueOf(type, text.toUpperCase(Locale.ROOT))); }
            catch (IllegalArgumentException exception) { return DataResult.error(() -> "invalid " + type.getSimpleName() + ": " + text); }
        }, value -> value.name().toLowerCase(Locale.ROOT));
    }

    private static Codec<Double> finiteRange(String name, double min, double max) {
        return Codec.doubleRange(min, max);
    }

    private static double finite(double value, double fallback, double min, double max) {
        return Double.isFinite(value) ? Math.max(min, Math.min(max, value)) : fallback;
    }
}
