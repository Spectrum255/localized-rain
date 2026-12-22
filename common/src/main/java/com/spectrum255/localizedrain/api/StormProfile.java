package com.spectrum255.localizedrain.api;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.spectrum255.localizedrain.Constants;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;

/**
 * 数据驱动风暴档案：形状、阶段序列、环境调制参数、允许生成的维度与生物群系。JSON 路径 data/<ns>/localizedrain/storm_profile/<id>.json。
 *
 * @param natural 是否允许自然生成，默认 true；被加进 {@code natural} 标签时该字段仍须为 true（白名单交集）
 */
public record StormProfile(int weight, boolean natural, double speedMultiplier, Range radius,
                           VerticalMode vertical, List<Stage> stages, Environment environment,
                           List<StormBiomeSelector> biomes, List<DimensionSelector> dimensions,
                           SkylightMode skylight, double baseRadius, double baseSpeed,
                           List<Double> initialVelocity, boolean windAffected,
                           Optional<SpawnDirection> spawnDirection) {

    /** {@code base_radius} 的缺省值：0 表示不启用基础半径，保持「生成半径 × 阶段缩放」的旧行为。 */
    public static final double NO_BASE_RADIUS = 0.0D;

    /**
     * 「纯参数 create」的合成基底：字段与「空 JSON 经 codec + sanitize」的结果一致，
     * 但直接构造，避免空档案被 sanitize 补默认阶段并刷一条「has no stages」假警告。
     *
     * <p>命令行与 API 共用；改这里之前先确认 {@code StormCreateCommand} 的语义没有被改掉。</p>
     */
    public static StormProfile defaultForCommands() {
        return new StormProfile(10, true, 1.0D, new Range(150.0D, 300.0D), VerticalMode.SURFACE,
                List.of(), new Environment(true, 0.002D, 0.001D), List.of(), List.of(),
                SkylightMode.ANY, 0.0D, 0.0D, List.of(), true, Optional.empty());
    }

    /** 基础半径是否已显式设置。 */
    public boolean hasBaseRadius() {
        return this.baseRadius > 0.0D;
    }

    /** {@code initial_velocity} 的 X 分量（格/tick），未设置时为 0。 */
    public double initialVelocityX() {
        return this.initialVelocity.size() == 2 ? this.initialVelocity.get(0) : 0.0D;
    }

    /** {@code initial_velocity} 的 Z 分量（格/tick），未设置时为 0。 */
    public double initialVelocityZ() {
        return this.initialVelocity.size() == 2 ? this.initialVelocity.get(1) : 0.0D;
    }

    /** 是否带初始速度（龙卷风等需要脱离风场方向的风暴）。 */
    public boolean hasInitialVelocity() {
        return initialVelocityX() != 0.0D || initialVelocityZ() != 0.0D;
    }

    /** 竖直判定模式。 */
    public enum VerticalMode implements StringRepresentable {
        SURFACE("surface"), BAND("band"), COLUMN("column");

        public static final Codec<VerticalMode> CODEC = StringRepresentable.fromEnum(VerticalMode::values);
        /** 容错版：未知值回退 {@link #SURFACE}，避免一个笔误中止整个世界加载。 */
        public static final Codec<VerticalMode> TOLERANT_CODEC = Codec.STRING.comapFlatMap(
                value -> {
                    for (VerticalMode mode : values()) {
                        if (mode.name.equalsIgnoreCase(value)) {
                            return DataResult.success(mode);
                        }
                    }
                    Constants.LOG.warn("[localizedrain] unknown storm vertical mode '{}', using surface", value);
                    return DataResult.success(SURFACE);
                },
                VerticalMode::getSerializedName);
        private final String name;

        VerticalMode(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return this.name;
        }
    }

    /** 二元区间，JSON 里写作 [min, max]。 */
    public record Range(double min, double max) {
        public static final Codec<Range> CODEC = Codec.list(Codec.DOUBLE)
                .comapFlatMap(list -> {
                            if (list.size() == 2) {
                                return DataResult.success(new Range(list.get(0), list.get(1)));
                            }
                            double first = list.isEmpty() ? 0.0D : list.get(0);
                            Constants.LOG.warn("[localizedrain] expected [min, max], got {} value(s); using [{}, {}]",
                                    list.size(), first, first);
                            return DataResult.success(new Range(first, first));
                        },
                        range -> List.of(range.min(), range.max()));

        public float lerp(float delta) {
            return (float) (this.min + (this.max - this.min) * delta);
        }
    }

    /** 单个阶段。阈值字段缺省表示该档案不启用对应阈值。 */
    public record Stage(Identifier type, int minTicks, int maxTicks, Range rain, Range thunder,
                        Range radiusScale, Optional<Float> advanceWhenMoisture, Optional<Float> dieWhenMoisture,
                        List<Transition> transitions) {
        private static final Identifier DEFAULT_TYPE = Identifier.fromNamespaceAndPath(Constants.MOD_ID, "rain");
        /** 容错版资源位置：非法 id 回退内置降雨类型并给出 warn 级解析消息。 */
        public static final Codec<Identifier> TOLERANT_TYPE_CODEC = Codec.STRING.comapFlatMap(
                value -> {
                    Identifier id = Identifier.tryParse(value);
                    if (id != null) {
                        return DataResult.success(id);
                    }
                    Constants.LOG.warn("[localizedrain] invalid weather type '{}', using localizedrain:rain", value);
                    return DataResult.success(DEFAULT_TYPE);
                },
                Identifier::toString);
        public static final Codec<Stage> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                TOLERANT_TYPE_CODEC.fieldOf("type").forGetter(Stage::type),
                Codec.INT.optionalFieldOf("min_ticks", 4000).forGetter(Stage::minTicks),
                Codec.INT.optionalFieldOf("max_ticks", 8000).forGetter(Stage::maxTicks),
                Range.CODEC.optionalFieldOf("rain", new Range(0.4D, 0.8D)).forGetter(Stage::rain),
                Range.CODEC.optionalFieldOf("thunder", new Range(0.0D, 0.0D)).forGetter(Stage::thunder),
                Range.CODEC.optionalFieldOf("radius_scale", new Range(1.0D, 1.0D)).forGetter(Stage::radiusScale),
                Codec.FLOAT.optionalFieldOf("advance_when_moisture").forGetter(Stage::advanceWhenMoisture),
                Codec.FLOAT.optionalFieldOf("die_when_moisture").forGetter(Stage::dieWhenMoisture),
                Transition.CODEC.listOf().optionalFieldOf("transitions", List.of()).forGetter(Stage::transitions)
        ).apply(instance, Stage::new));
    }

    /**
     * 阶段分支：按权重从当前阶段演化到目标阶段；条件缺省表示不限制。
     * {@code type} 可选，用于覆盖目标阶段的天气类型（例如雷暴分支）。
     */
    public record Transition(int stage, int weight, Optional<Float> minMoisture, Optional<Float> maxMoisture,
                             Optional<Float> minTemperature, Optional<Float> maxTemperature,
                             Optional<Identifier> type) {
        public static final Codec<Transition> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.INT.fieldOf("stage").forGetter(Transition::stage),
                Codec.INT.optionalFieldOf("weight", 1).forGetter(Transition::weight),
                Codec.FLOAT.optionalFieldOf("min_moisture").forGetter(Transition::minMoisture),
                Codec.FLOAT.optionalFieldOf("max_moisture").forGetter(Transition::maxMoisture),
                Codec.FLOAT.optionalFieldOf("min_temperature").forGetter(Transition::minTemperature),
                Codec.FLOAT.optionalFieldOf("max_temperature").forGetter(Transition::maxTemperature),
                Stage.TOLERANT_TYPE_CODEC.optionalFieldOf("type").forGetter(Transition::type)
        ).apply(instance, Transition::new));
    }

    /** 环境层参数。 */
    public record Environment(boolean stageSpeedFromMoisture, double moistureGain, double moistureDecay) {
        public static final Codec<Environment> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.BOOL.optionalFieldOf("stage_speed_from_moisture", true).forGetter(Environment::stageSpeedFromMoisture),
                Codec.DOUBLE.optionalFieldOf("moisture_gain", 0.002D).forGetter(Environment::moistureGain),
                Codec.DOUBLE.optionalFieldOf("moisture_decay", 0.001D).forGetter(Environment::moistureDecay)
        ).apply(instance, Environment::new));
    }

    /** 维度的天光要求，与 {@code dimensions} 列表叠加生效；定义见 {@link SkylightMode}。 */

    private static final Codec<StormProfile> RECORD_CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.INT.optionalFieldOf("weight", 10).forGetter(StormProfile::weight),
            Codec.BOOL.optionalFieldOf("natural", true).forGetter(StormProfile::natural),
            Codec.DOUBLE.optionalFieldOf("speed_multiplier", 1.0D).forGetter(StormProfile::speedMultiplier),
            Range.CODEC.optionalFieldOf("radius", new Range(150.0D, 300.0D)).forGetter(StormProfile::radius),
            VerticalMode.TOLERANT_CODEC.optionalFieldOf("vertical", VerticalMode.SURFACE).forGetter(StormProfile::vertical),
            Stage.CODEC.listOf().optionalFieldOf("stages", List.of()).forGetter(StormProfile::stages),
            Environment.CODEC.optionalFieldOf("environment", new Environment(true, 0.002D, 0.001D))
                    .forGetter(StormProfile::environment),
            StormBiomeSelector.CODEC.listOf().optionalFieldOf("biomes", List.of())
                    .forGetter(StormProfile::biomes),
            DimensionSelector.CODEC.listOf().optionalFieldOf("dimensions", List.of())
                    .forGetter(StormProfile::dimensions),
            SkylightMode.CODEC.optionalFieldOf("skylight", SkylightMode.ANY)
                    .forGetter(StormProfile::skylight),
            // 基础半径：阶段 radius_scale 的基准；缺省 0 表示沿用生成时随机半径
            Codec.DOUBLE.optionalFieldOf("base_radius", NO_BASE_RADIUS).forGetter(StormProfile::baseRadius),
            // 基础移速（格/tick）：叠加在风驱动速度上，0 = 完全随风
            Codec.DOUBLE.optionalFieldOf("base_speed", 0.0D).forGetter(StormProfile::baseSpeed),
            // 初始速度向量 [x, z]（格/tick）：与风场向量合成，缺省 [] = 无初始速度
            Codec.DOUBLE.listOf().optionalFieldOf("initial_velocity", List.of())
                    .forGetter(StormProfile::initialVelocity),
            // 是否受风场影响：false 时只用 initial_velocity 漂移（龙卷风）
            Codec.BOOL.optionalFieldOf("wind_affected", true).forGetter(StormProfile::windAffected),
            // 施法者朝向：仅在带施法者（caster）生成风暴时生效，见 SpawnDirection
            SpawnDirection.CODEC.optionalFieldOf("spawn_direction").forGetter(StormProfile::spawnDirection)
    ).apply(instance, StormProfile::new));

    /**
     * 读档时把越界数值修正到可用范围，而不是报错：
     * 数据包加载器对 codec error 会中止整个世界加载（不是跳过单个档案）。区间允许 min &gt; max，
     * 表示该阶段内数值从 min 递减到 max（强度渐变、半径收缩）。没有任何阶段时补一个默认降雨阶段。
     */
    public static final Codec<StormProfile> CODEC = RECORD_CODEC.flatXmap(StormProfile::sanitize, DataResult::success);

    private static DataResult<StormProfile> sanitize(StormProfile profile) {
        // 数据包注册表 codec error 会中止整个世界加载（不是跳过单个档案）：空阶段时补一个默认降雨阶段。
        boolean emptyStages = profile.stages().isEmpty();
        int stageCount = Math.max(1, profile.stages().size());
        List<Stage> stages = new ArrayList<>(stageCount);
        if (emptyStages) {
            stages.add(new Stage(Identifier.fromNamespaceAndPath(Constants.MOD_ID, "rain"),
                    4000, 8000, new Range(0.4D, 0.7D), new Range(0.0D, 0.0D), new Range(1.0D, 1.0D),
                    Optional.empty(), Optional.empty(), List.of()));
        }
        for (Stage stage : profile.stages()) {
            int minTicks = Math.max(1, stage.minTicks());
            int maxTicks = Math.max(minTicks, stage.maxTicks());
            Range rain = clamp(stage.rain(), 0.0D, 1.0D);
            Range thunder = clamp(stage.thunder(), 0.0D, 1.0D);
            Range scale = clamp(stage.radiusScale(), 0.0D, 4.0D);
            Optional<Float> advance = stage.advanceWhenMoisture().map(StormProfile::clamp01);
            Optional<Float> die = stage.dieWhenMoisture().map(StormProfile::clamp01);
            stages.add(new Stage(stage.type(), minTicks, maxTicks, rain, thunder, scale, advance, die,
                    sanitizeTransitions(stage.transitions(), stageCount)));
        }
        // 半径是随机生成区间，顺序无意义：统一整理为升序（旧实现会把递减区间压成 [min, min]）
        double lowRadius = Math.min(profile.radius().min(), profile.radius().max());
        double highRadius = Math.max(profile.radius().min(), profile.radius().max());
        double minRadius = Math.max(1.0D, lowRadius);
        double maxRadius = Math.max(minRadius, highRadius);
        // 权重参与生成抽样：下限 1，上限收窄到 100 万，避免数据包写极端值时抽样总和不必要地巨大
        int weight = Math.min(1_000_000, Math.max(1, profile.weight()));
        // 速度倍率来自数据包：必须校验有限值并夹上限，否则乘以风场/地形系数后可以突破 10 格/tick
        double rawSpeed = profile.speedMultiplier();
        double speed = Double.isFinite(rawSpeed) ? Math.min(8.0D, Math.max(0.01D, rawSpeed)) : 1.0D;
        // 基础半径 >0 才启用，并夹到 radius 区间：否则阶段缩放会把风暴撑出档案允许的大小
        double rawBaseRadius = profile.baseRadius();
        double baseRadius = Double.isFinite(rawBaseRadius) && rawBaseRadius > 0.0D
                ? Math.min(maxRadius, Math.max(minRadius, rawBaseRadius)) : NO_BASE_RADIUS;
        // 基础移速与速度倍率一样来自数据包：夹到 0–10（与 StormObject.MAX_VELOCITY 一致）
        double rawBaseSpeed = profile.baseSpeed();
        double baseSpeed = Double.isFinite(rawBaseSpeed) ? Math.min(10.0D, Math.max(0.0D, rawBaseSpeed)) : 0.0D;
        // 初始速度：数据包写 [x, z]；缺省/写错按 0 处理，逐轴夹 ±10（与 StormObject.MAX_VELOCITY 一致）
        List<Double> rawVelocity = profile.initialVelocity();
        double initialVelocityX = 0.0D;
        double initialVelocityZ = 0.0D;
        // 缺省值保持空列表，不要规范成 [0,0]：那会让「没有写该字段」的档案与规范化结果不等，
        // 从而触发下面的「values were clamped」假警告（内置档案全部中招，真正的越界反而被淹没）。
        List<Double> normalizedVelocity = rawVelocity;
        if (rawVelocity.size() == 2) {
            initialVelocityX = clampVelocityComponent(rawVelocity.get(0));
            initialVelocityZ = clampVelocityComponent(rawVelocity.get(1));
            normalizedVelocity = List.of(initialVelocityX, initialVelocityZ);
        } else if (!rawVelocity.isEmpty()) {
            Constants.LOG.warn(
                    "[localizedrain] expected initial_velocity [x, z], got {} value(s); ignoring it",
                    rawVelocity.size());
        }
        List<StormBiomeSelector> biomes = new ArrayList<>(profile.biomes().size());
        StormBiomeSelector firstInvalidBiome = null;
        for (StormBiomeSelector selector : profile.biomes()) {
            if (selector.kind() == StormBiomeSelector.Kind.INVALID) {
                if (firstInvalidBiome == null) {
                    firstInvalidBiome = selector;   // 非法写法读档时丢弃，避免一个笔误中止整个世界加载
                }
                continue;
            }
            if (!biomes.contains(selector)) {
                biomes.add(selector);
            }
        }
        List<DimensionSelector> dimensions = new ArrayList<>(profile.dimensions().size());
        DimensionSelector firstInvalidDimension = null;
        for (DimensionSelector selector : profile.dimensions()) {
            if (selector.kind() == DimensionSelector.Kind.INVALID) {
                if (firstInvalidDimension == null) {
                    firstInvalidDimension = selector;
                }
                continue;
            }
            if (!dimensions.contains(selector)) {
                dimensions.add(selector);
            }
        }
        // 原列表非空但全部写错：保留一个非法项，让列表仍然「有限制」，
        // 否则过滤后列表为空会被当成「不限制」，笔误反而变成全群系/全维度生成。
        // INVALID 选择器的 test 恒为 false，所以结果就是该档案永远不匹配。
        boolean biomeAllInvalid = biomes.isEmpty() && firstInvalidBiome != null;
        if (biomeAllInvalid) {
            biomes.add(firstInvalidBiome);
        }
        boolean dimensionAllInvalid = dimensions.isEmpty() && firstInvalidDimension != null;
        if (dimensionAllInvalid) {
            dimensions.add(firstInvalidDimension);
        }
        StormProfile result = new StormProfile(weight, profile.natural(), speed,
                new Range(minRadius, maxRadius), profile.vertical(), List.copyOf(stages), profile.environment(),
                List.copyOf(biomes), List.copyOf(dimensions), profile.skylight(), baseRadius, baseSpeed,
                normalizedVelocity, profile.windAffected(), sanitizeSpawnDirection(profile.spawnDirection()));
        if (biomeAllInvalid) {
            Constants.LOG.warn("[localizedrain] storm profile has no valid biomes selectors; it will never spawn in any biome");
        } else if (firstInvalidBiome != null) {
            Constants.LOG.warn("[localizedrain] storm profile has invalid biomes selectors; ignored them");
        }
        if (dimensionAllInvalid) {
            Constants.LOG.warn("[localizedrain] storm profile has no valid dimensions selectors; it will never spawn in any dimension");
        } else if (firstInvalidDimension != null) {
            Constants.LOG.warn("[localizedrain] storm profile has invalid dimensions selectors; ignored them");
        }
        if (!result.equals(profile)) {
            if (emptyStages) {
                Constants.LOG.warn("[localizedrain] storm profile has no stages; added a default rain stage");
            } else {
                Constants.LOG.warn(
                        "[localizedrain] storm profile values were clamped to a valid range; check its JSON (stages={}, radius=[{}, {}])",
                        stages.size(), minRadius, maxRadius);
            }
        }
        return DataResult.success(result);
    }

    /** 分支目标越界钳到末阶段、权重 1–1e6、条件夹到 0–1；其余字段保持原样。 */
    private static List<Transition> sanitizeTransitions(List<Transition> raw, int stageCount) {
        if (raw.isEmpty()) {
            return List.of();
        }
        List<Transition> transitions = new ArrayList<>(raw.size());
        for (Transition transition : raw) {
            int target = Math.max(0, Math.min(stageCount - 1, transition.stage()));
            int weight = Math.min(1_000_000, Math.max(1, transition.weight()));
            transitions.add(new Transition(target, weight,
                    transition.minMoisture().map(StormProfile::clamp01),
                    transition.maxMoisture().map(StormProfile::clamp01),
                    transition.minTemperature().map(StormProfile::clamp01),
                    transition.maxTemperature().map(StormProfile::clamp01),
                    transition.type()));
        }
        return List.copyOf(transitions);
    }

    /** 是否有任一阶段的天气类型允许落雷；无天光维度据此拒绝雷暴档案（不只检查 stage 0）。 */
    public boolean hasThunderStage(ServerLevel level) {
        for (Stage stage : this.stages) {
            if (WeatherTypes.byId(level, stage.type()).allowsThunder()) {
                return true;
            }
        }
        return false;
    }

    /** 是否显式声明了允许生成的生物群系列表。 */
    public boolean restrictsBiomes() {
        return !this.biomes.isEmpty();
    }

    /** 显式 dimensions 列表是否允许该维度；列表为空表示不限维度（任何已注册维度都行）。 */
    public boolean allowsDimension(Level level) {
        if (this.dimensions.isEmpty()) {
            return true;
        }
        for (DimensionSelector selector : this.dimensions) {
            if (selector.test(level)) {
                return true;
            }
        }
        return false;
    }

    /** 天光要求：{@code REQUIRED} 只允许有天光维度，{@code FORBIDDEN} 只允许无天光维度。 */
    public boolean allowsSkylight(Level level) {
        boolean skylit = level.dimensionType().hasSkyLight();
        return switch (this.skylight) {
            case ANY -> true;
            case REQUIRED -> skylit;
            case FORBIDDEN -> !skylit;
        };
    }

    /** 显式 biomes 列表是否允许该群系；列表为空时返回 true（交给默认筛选）。 */
    public boolean allowsBiome(Holder<Biome> biome) {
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

    /**
     * 没有显式 biomes 时使用的默认生物群系筛选：会下雨的 {@link VerticalMode#SURFACE} 风暴
     * 只落在会降水的群系里；洞穴/整列档案不受此限制。
     */
    /**
     * 档案没有显式 biomes 列表时的默认筛选。
     *
     * <p>判断依据是「天气类型是否有降水能力」（{@link WeatherType#hasPrecipitation()}），不是阶段里的
     * rain 强度：纯降雪档案即使 rain = 0 也应该只落在会降水的群系；纯特效云团即使写了 rain &gt; 0
     * 也不该被错误地限制到降水群系。</p>
     */
    public boolean defaultBiomeAllowed(ServerLevel level, Holder<Biome> biome) {
        if (this.vertical != VerticalMode.SURFACE) {
            return true;
        }
        for (Stage stage : this.stages) {
            WeatherType type = WeatherTypes.resolve(level, stage.type());
            if (type != null && type.hasPrecipitation()) {
                return biome.value().hasPrecipitation();
            }
        }
        return true;
    }

    /** 两个端点各自夹到 [low, high]，保留顺序（min &gt; max 表示递减）。 */
    private static Range clamp(Range range, double low, double high) {
        double min = Math.max(low, Math.min(high, range.min()));
        double max = Math.max(low, Math.min(high, range.max()));
        return new Range(min, max);
    }

    private static float clamp01(float value) {
        return Math.max(0.0F, Math.min(1.0F, value));
    }

    /** 初始速度分量：非有限值归零，逐轴夹到 ±10（与 StormObject.MAX_VELOCITY 一致）。 */
    private static double clampVelocityComponent(double value) {
        return Double.isFinite(value) ? Math.max(-10.0D, Math.min(10.0D, value)) : 0.0D;
    }

    /**
     * 施法者朝向：风暴由某个实体（指令执行者 / API 传入的实体）生成时，以该实体的水平视线为基准方向。
     * 只影响「生成那一次」：位置平移与初速度都按基准方向计算，之后再按正常规则演化。
     *
     * @param yawOffset 角度偏移（度，正数沿顺时针方向，即向右偏）
     * @param distance  生成点沿基准方向平移的格数（{@code position=true} 时生效）
     * @param position  是否把生成点沿基准方向平移 {@code distance} 格
     * @param velocity  是否把初速度改为「基准方向 × speed」并钉死（不再受风场影响）
     * @param speed     初速度大小（格/tick）；{@code <= 0} 时取档案 {@code initial_velocity} 的模长
     */
    public record SpawnDirection(double yawOffset, double distance, boolean position,
                                 boolean velocity, double speed) {
        public static final SpawnDirection NONE = new SpawnDirection(0.0D, 0.0D, false, false, 0.0D);

        public static final Codec<SpawnDirection> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.DOUBLE.optionalFieldOf("yaw_offset", 0.0D).forGetter(SpawnDirection::yawOffset),
                Codec.DOUBLE.optionalFieldOf("distance", 0.0D).forGetter(SpawnDirection::distance),
                Codec.BOOL.optionalFieldOf("position", true).forGetter(SpawnDirection::position),
                Codec.BOOL.optionalFieldOf("velocity", true).forGetter(SpawnDirection::velocity),
                Codec.DOUBLE.optionalFieldOf("speed", 0.0D).forGetter(SpawnDirection::speed)
        ).apply(instance, SpawnDirection::new));
    }

    /** 越界值夹紧而不是报错：数据包写错一个数字不该中止世界加载。 */
    private static Optional<SpawnDirection> sanitizeSpawnDirection(Optional<SpawnDirection> raw) {
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        SpawnDirection value = raw.get();
        double yaw = Double.isFinite(value.yawOffset()) ? value.yawOffset() : 0.0D;
        double distance = Double.isFinite(value.distance())
                ? Math.max(0.0D, Math.min(4096.0D, value.distance())) : 0.0D;
        double speed = Double.isFinite(value.speed()) ? Math.max(0.0D, Math.min(10.0D, value.speed())) : 0.0D;
        return Optional.of(new SpawnDirection(yaw, distance, value.position(), value.velocity(), speed));
    }

    /** 取指定阶段的强度区间；索引越界时钳到末阶段。 */
    public Stage stage(int index) {
        return this.stages.get(Math.min(Math.max(index, 0), this.stages.size() - 1));
    }
}
