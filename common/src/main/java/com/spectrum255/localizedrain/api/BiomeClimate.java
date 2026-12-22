package com.spectrum255.localizedrain.api;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Optional;
import net.minecraft.resources.Identifier;

/**
 * 数据包注册表 {@code localizedrain:biome_climate} 的条目：给生物群系指定「常态天气」。
 *
 * <p>写法示例（{@code data/<ns>/localizedrain/biome_climate/desert.json}）：</p>
 * <pre>{@code
 * {
 *   "biomes": ["#minecraft:is_desert"],
 *   "default_weather": "localizedrain:sandstorm",
 *   "clear_weight": 0.35,
 *   "periods": [
 *     { "from": 0,     "to": 6000,  "weather": "localizedrain:sandstorm" },
 *     { "from": 12000, "to": 18000, "weather": "minecraft:clear" }
 *   ]
 * }
 * }</pre>
 *
 * <p>语义：命中该气候的群系，天气池由「常态天气」与「晴天」按 {@code clear_weight}
 * 加权组成——晴天不再是默认，而是池里的一项；{@code periods} 按
 * {@code dayTime % 24000} 在时段内覆盖常态天气。</p>
 */
public record BiomeClimate(List<StormBiomeSelector> biomes, Identifier defaultWeather,
                           double clearWeight, List<Period> periods, Optional<WindOverride> wind) {

    /** Optional per-biome overrides for the local wind field. */
    public record WindOverride(double pressure, double biasX, double biasZ,
                               Optional<Double> diurnal, double valley) {
        private static final Codec<Double> PRESSURE = Codec.doubleRange(-8.0D, 8.0D);
        private static final Codec<Double> BIAS = Codec.doubleRange(-4.0D, 4.0D);
        private static final Codec<Double> DIURNAL = Codec.doubleRange(-1.0D, 1.0D);
        private static final Codec<Double> VALLEY = Codec.doubleRange(0.0D, 4.0D);
        private static final Codec<List<Double>> BIAS_PAIR = BIAS.listOf(2, 2);

        public static final Codec<WindOverride> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                PRESSURE.optionalFieldOf("pressure", 0.0D).forGetter(WindOverride::pressure),
                BIAS_PAIR.optionalFieldOf("bias", List.of(0.0D, 0.0D)).forGetter(value ->
                        List.of(value.biasX(), value.biasZ())),
                DIURNAL.optionalFieldOf("diurnal").forGetter(WindOverride::diurnal),
                VALLEY.optionalFieldOf("valley", 1.0D).forGetter(WindOverride::valley)
        ).apply(instance, (pressure, bias, diurnal, valley) -> new WindOverride(
                pressure, bias.get(0), bias.get(1), diurnal, valley)));

        public WindOverride {
            diurnal = diurnal == null ? Optional.empty() : diurnal;
            if (!Double.isFinite(pressure) || pressure < -8.0D || pressure > 8.0D
                    || !Double.isFinite(biasX) || biasX < -4.0D || biasX > 4.0D
                    || !Double.isFinite(biasZ) || biasZ < -4.0D || biasZ > 4.0D
                    || !Double.isFinite(valley) || valley < 0.0D || valley > 4.0D
                    || diurnal.stream().anyMatch(value -> !Double.isFinite(value) || value < -1.0D || value > 1.0D)) {
                throw new IllegalArgumentException("Wind override values are outside their supported ranges");
            }
        }
    }

    /** 一天内的一个时段；{@code [from, to)}，允许跨午夜（from > to 时表示环绕）。 */
    public record Period(int from, int to, Identifier weather) {

        public static final Codec<Period> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("from").forGetter(Period::from),
                Codec.INT.fieldOf("to").forGetter(Period::to),
                Identifier.CODEC.fieldOf("weather").forGetter(Period::weather)
        ).apply(instance, Period::new));

        /** 该时段是否覆盖给定的游戏时间；越界/非法区间一律不命中。 */
        public boolean matches(long dayTime) {
            if (this.from < 0 || this.to < 0 || this.from > 24000 || this.to > 24000) {
                return false;
            }
            long time = Math.floorMod(dayTime, 24000L);
            if (this.from <= this.to) {
                return time >= this.from && time < this.to;
            }
            return time >= this.from || time < this.to;
        }
    }

    public static final Codec<BiomeClimate> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            StormBiomeSelector.CODEC.listOf().optionalFieldOf("biomes", List.of()).forGetter(BiomeClimate::biomes),
            Identifier.CODEC.fieldOf("default_weather").forGetter(BiomeClimate::defaultWeather),
            Codec.DOUBLE.optionalFieldOf("clear_weight", 0.3D).forGetter(BiomeClimate::clearWeight),
            Period.CODEC.listOf().optionalFieldOf("periods", List.of()).forGetter(BiomeClimate::periods),
            WindOverride.CODEC.optionalFieldOf("wind").forGetter(BiomeClimate::wind)
    ).apply(instance, BiomeClimate::new));

    /** Source-compatible constructor for climates created by integrations before wind overrides existed. */
    public BiomeClimate(List<StormBiomeSelector> biomes, Identifier defaultWeather,
                        double clearWeight, List<Period> periods) {
        this(biomes, defaultWeather, clearWeight, periods, Optional.empty());
    }

    public BiomeClimate {
        biomes = biomes == null ? List.of() : List.copyOf(biomes);
        periods = periods == null ? List.of() : List.copyOf(periods);
        wind = wind == null ? Optional.empty() : wind;
        clearWeight = Double.isFinite(clearWeight) ? Math.max(0.0D, Math.min(1.0D, clearWeight)) : 0.0D;
    }

    /** 该气候是否匹配给定的生物群系；{@code biomes} 为空表示「所有群系」。 */
    public boolean matches(net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> biome) {
        if (this.biomes.isEmpty()) {
            return true;
        }
        for (StormBiomeSelector selector : this.biomes) {
            if (selector.test(biome)) {
                return true;
            }
        }
        return false;
    }
}
