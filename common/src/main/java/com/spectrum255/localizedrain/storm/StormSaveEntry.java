package com.spectrum255.localizedrain.storm;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.spectrum255.localizedrain.Constants;
import com.spectrum255.localizedrain.api.StormAnchor;
import com.spectrum255.localizedrain.api.StormProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * 单条风暴的<b>存档快照</b>（G2-S4 / S-A）：源线 {@code StormObject.save()} 与
 * {@code StormObject.load(CompoundTag)}（SRC {@code storm/StormObject.java} 的 {@code save()} 与
 * {@code load(CompoundTag)} 两个方法，锚点解析走同类的 {@code readAnchor(CompoundTag)}）的逐字段对应物。
 *
 * <p><b>它不是什么</b>：不是运行期风暴对象。速度推进、钉死语义、阶段计时、落雷、
 * SURFACE/BAND/COLUMN 判定、锚点解析宽限期都属 S-C，落在那时移植的 {@code StormObject} 上；
 * 本片只提供「磁盘上那 29 个无条件键 + 10 个条件键（共 34 个字段）+ 读档钳制」这一层数据契约，S-C 负责
 * {@code StormObject <-> StormSaveEntry} 的双向映射（见 S-A 交付记录的待接点表）。</p>
 *
 * <p><b>为什么用命令式 {@link CompoundTag} 读写而不是 {@code RecordCodecBuilder}</b>：
 * 源线读档用的是 {@code CompoundTag} 的取值器语义（缺键 / 错类型都回落成该类型的零值，
 * 再经 {@code finiteOr} 与 {@code Mth.clamp} 收敛）。26.3 的 DFU 是 10.0.21，
 * {@code optionalFieldOf(name, default)} 在「值恰好等于默认值」时<b>不写键</b>
 * （取证 {@code com/mojang/serialization/Codec#optionalFieldOf} 的实现，视图 [dfu]：
 * {@code Objects.equals(a, defaultValue) ? Optional.empty() : Optional.of(a)} 那一分支），
 * 而源线这些键是<b>无条件写</b>的（SRC {@code storm/StormObject.java} 的 {@code save()} 方法体逐键
 *  {@code put}，没有任何「等于默认值就不写」的分支）；改用声明式字段会静默改变落盘形状。
 * 同理，声明式的「非宽容」字段遇到错类型会丢弃整条目，而源线是按零值继续。
 * 因此这里把 codec 做成 {@code CompoundTag} 层的双向映射（{@link #CODEC}），
 * 内部逐行照抄源线，行为与源线一一对齐；键名与类型仍由本类单点定义。</p>
 *
 * <p><b>本线唯一一处有意的行为改进</b>：源线 {@code load(CompoundTag)} 用 {@code tag.getUUID("id")}
 *  取主 id，在键缺失或
 * 形状不对时抛异常，异常会一路撞到 {@code SavedData.Factory} 的读档 lambda，导致<b>整个维度风暴存档被丢弃</b>。
 * 本类把同样的情形收敛成「这一条目无效」（{@link #read(CompoundTag)} 返回 error），
 * 由 {@link StormData} 记录日志后跳过该条，其余条目照常恢复。
 * 键名、键类型、钳制区间、缺省值一律不变，所以这不构成格式变化（风暴存档标尺仍是
 * {@link StormData#DATA_VERSION}）。</p>
 *
 * <p><b>不落盘的源线字段</b>（由 S-C 在 {@code StormObject} 上重建，不是遗漏）：
 * {@code cachedProfile}/{@code profileResolved}（档案解析缓存）、{@code radiusMin}/{@code radiusMax}/
 * {@code baseRadius}（档案区间缓存）、{@code anchorPos}（源线 {@code load(CompoundTag)} 里由 {@code x}/{@code minY}/{@code z}
 * 现算）、{@code anchorMissTicks}、{@code capabilityType} 与两个能力位、{@code pendingDying*}/
 * {@code dyingBlockedUntil}、四个 {@code terrain*} 采样缓存、{@code localWind*} 三个缓存、
 * {@code farDespawn}、{@code stageScale}、{@code lastTransitionFrom}。</p>
 */
public record StormSaveEntry(
        UUID id,
        Identifier profileId,
        StormProfile embeddedProfile,
        Identifier typeOverride,
        Identifier stageTypeOverride,
        StormProfile.VerticalMode verticalMode,
        double minY,
        double maxY,
        double x,
        double z,
        double radius,
        double velocityX,
        double velocityZ,
        boolean pinnedVelocity,
        boolean pinnedByAnchor,
        boolean radiusExplicit,
        int stageIndex,
        double stageTicksLeft,
        double stageTicksTotal,
        float rainIntensity,
        float thunderIntensity,
        float temperature,
        float moisture,
        Float rainOverride,
        Float thunderOverride,
        boolean manual,
        boolean dying,
        int dyingTicksLeft,
        int lifeTicksLeft,
        int farTicks,
        long spawnGameTime,
        long seed,
        long mergeImmuneUntil,
        StormAnchor anchor) {

    // —— 落盘键名（单一来源；StormSaveGatesTest 按这张表冻结键集，改名等于升存档标尺）——
    static final String KEY_ID = "id";
    static final String KEY_PROFILE = "profile";
    static final String KEY_EMBEDDED_PROFILE = "embedded_profile";
    static final String KEY_TYPE_OVERRIDE = "type_override";
    static final String KEY_STAGE_TYPE_OVERRIDE = "stage_type_override";
    static final String KEY_VERTICAL = "vertical";
    static final String KEY_MIN_Y = "min_y";
    static final String KEY_MAX_Y = "max_y";
    static final String KEY_X = "x";
    static final String KEY_Z = "z";
    static final String KEY_RADIUS = "radius";
    static final String KEY_VELOCITY_X = "vx";
    static final String KEY_VELOCITY_Z = "vz";
    static final String KEY_PINNED = "pinned";
    static final String KEY_PINNED_BY_ANCHOR = "pinned_by_anchor";
    static final String KEY_RADIUS_EXPLICIT = "radius_explicit";
    static final String KEY_STAGE = "stage";
    static final String KEY_STAGE_LEFT = "stage_left";
    static final String KEY_STAGE_TOTAL = "stage_total";
    static final String KEY_RAIN = "rain";
    static final String KEY_THUNDER = "thunder";
    static final String KEY_TEMPERATURE = "temperature";
    static final String KEY_MOISTURE = "moisture";
    static final String KEY_RAIN_OVERRIDE = "rain_override";
    static final String KEY_THUNDER_OVERRIDE = "thunder_override";
    static final String KEY_MANUAL = "manual";
    static final String KEY_DYING = "dying";
    static final String KEY_DYING_LEFT = "dying_left";
    static final String KEY_LIFE_LEFT = "life_left";
    static final String KEY_FAR_TICKS = "far_ticks";
    static final String KEY_SPAWN = "spawn";
    static final String KEY_SEED = "seed";
    static final String KEY_MERGE_IMMUNE_UNTIL = "merge_immune_until";
    static final String KEY_ANCHOR_KIND = "anchor_kind";
    static final String KEY_ANCHOR_X = "anchor_x";
    static final String KEY_ANCHOR_Y = "anchor_y";
    static final String KEY_ANCHOR_Z = "anchor_z";
    static final String KEY_ANCHOR_BLOCK = "anchor_block";
    static final String KEY_ANCHOR_ENTITY = "anchor_entity";

    /**
     * 读档半径钳制区间，与源线 {@code StormObject.load(CompoundTag)} 里对 {@code radius} 的
     *  {@code Mth.clamp(..., 1.0D, 4096.0D)} 一致。
     * S-C 移植档案形状（{@code applyProfileShape}）时应引用本常量，不要再写第二份字面量（台账 I-4）。
     */
    public static final double RADIUS_MIN = 1.0D;
    public static final double RADIUS_MAX = 4096.0D;
    /** 半径键缺失 / 非有限时的回退值（源线 {@code StormObject.load(CompoundTag)} 的{@code finiteOr(..., 16.0D)}）。 */
    public static final double RADIUS_FALLBACK = 16.0D;
    /**
     * 温度与湿度的非有限回退值（源线 {@code StormObject.load(CompoundTag)} 的
     * {@code temperature}/{@code moisture} 两键）。注意：键<b>缺失</b>时源线拿到 0.0 而不是 0.5。
     */
    public static final float CLIMATE_FALLBACK = 0.5F;
    /**
     * {@code life_left} 缺键时的哨兵：不限制寿命（源线 {@code load(CompoundTag)} 里
     * {@code tag.contains("life_left") ? tag.getInt("life_left") : -1}）。
     */
    public static final int LIFE_TICKS_UNLIMITED = -1;

    /**
     * 条目 codec：载荷必须是 {@link CompoundTag}，因此 {@link StormData} 侧无需注册表也能编解码。
     * 非法输入（非复合标签、键类型不对、缺 id、缺档案 id）返回 error，由 {@link StormData} 记日志后跳过该条。
     */
    public static final Codec<StormSaveEntry> CODEC = CompoundTag.CODEC.flatXmap(
            StormSaveEntry::read, entry -> DataResult.success(entry.toTag()));

    /**
     * 读一条风暴存档。钳制与回退逐行对应源线 {@code StormObject.load(CompoundTag)}（SRC
     * {@code storm/StormObject.java}），顺序也保持一致：{@code maxY} 依赖已钳制的 {@code minY}，
     * {@code rain_override}/{@code thunder_override} 的存在性判断先于取值。
     */
    static DataResult<StormSaveEntry> read(CompoundTag tag) {
        UUID id = readUuid(tag, KEY_ID);
        // 源线 load() 用 ResourceLocation.tryParse，非法/空串得到 null，再由 StormData 的写回侧决定跳过；本类把「跳过」前移成 error。
        Identifier profileId = Identifier.tryParse(tag.getStringOr(KEY_PROFILE, ""));
        if (id == null) {
            return DataResult.error(() -> "storm save entry has no readable '" + KEY_ID + "' (UUID int array of size 4)");
        }
        if (profileId == null) {
            return DataResult.error(() -> "storm " + id + " has no usable '" + KEY_PROFILE + "' value: "
                    + tag.getStringOr(KEY_PROFILE, ""));
        }
        StormProfile embeddedProfile = null;
        // 源线 :552 先按 TAG_COMPOUND 判存在；26.3 的 getCompound(String) 已经是同款 instanceof 语义。
        CompoundTag embeddedTag = tag.getCompound(KEY_EMBEDDED_PROFILE).orElse(null);
        if (embeddedTag != null) {
            embeddedProfile = StormProfile.CODEC.parse(NbtOps.INSTANCE, embeddedTag).result().orElse(null);
            if (embeddedProfile == null) {
                Constants.LOG.warn("[localizedrain] storm {} has a corrupt embedded profile; falling back to registry", id);
            }
        }
        Identifier typeOverride = tag.contains(KEY_TYPE_OVERRIDE)
                ? Identifier.tryParse(tag.getStringOr(KEY_TYPE_OVERRIDE, "")) : null;
        Identifier stageTypeOverride = tag.contains(KEY_STAGE_TYPE_OVERRIDE)
                ? Identifier.tryParse(tag.getStringOr(KEY_STAGE_TYPE_OVERRIDE, "")) : null;
        StormProfile.VerticalMode verticalMode = StormProfile.VerticalMode.TOLERANT_CODEC
                .parse(NbtOps.INSTANCE, NbtOps.INSTANCE.createString(tag.getStringOr(KEY_VERTICAL, "")))
                .result().orElse(StormProfile.VerticalMode.SURFACE);
        // 存档可能被手改或旧版本写坏：NaN/Inf 会传染坐标、距离回收与客户端雨量，统一钳到安全值（源线 :569 的原注释）
        double x = finiteOr(tag.getDoubleOr(KEY_X, 0.0D), 0.0D);
        double z = finiteOr(tag.getDoubleOr(KEY_Z, 0.0D), 0.0D);
        double minY = finiteOr(tag.getDoubleOr(KEY_MIN_Y, 0.0D), 0.0D);
        double maxY = Math.max(minY, finiteOr(tag.getDoubleOr(KEY_MAX_Y, minY), minY));
        double radius = Mth.clamp(finiteOr(tag.getDoubleOr(KEY_RADIUS, 0.0D), RADIUS_FALLBACK), RADIUS_MIN, RADIUS_MAX);
        double velocityX = StormTuning.clampVelocity(tag.getDoubleOr(KEY_VELOCITY_X, 0.0D));
        double velocityZ = StormTuning.clampVelocity(tag.getDoubleOr(KEY_VELOCITY_Z, 0.0D));
        double stageTicksLeft = Math.max(0.0D, finiteOr(tag.getDoubleOr(KEY_STAGE_LEFT, 0.0D), 0.0D));
        double stageTicksTotal = Math.max(0.0D, finiteOr(tag.getDoubleOr(KEY_STAGE_TOTAL, 0.0D), 0.0D));
        float rainIntensity = Mth.clamp(finiteOr(tag.getFloatOr(KEY_RAIN, 0.0F), 0.0F), 0.0F, 1.0F);
        float thunderIntensity = Mth.clamp(finiteOr(tag.getFloatOr(KEY_THUNDER, 0.0F), 0.0F), 0.0F, 1.0F);
        float temperature = Mth.clamp(finiteOr(tag.getFloatOr(KEY_TEMPERATURE, 0.0F), CLIMATE_FALLBACK), 0.0F, 1.0F);
        float moisture = Mth.clamp(finiteOr(tag.getFloatOr(KEY_MOISTURE, 0.0F), CLIMATE_FALLBACK), 0.0F, 1.0F);
        Float rainOverride = tag.contains(KEY_RAIN_OVERRIDE)
                ? Mth.clamp(finiteOr(tag.getFloatOr(KEY_RAIN_OVERRIDE, 0.0F), 0.0F), 0.0F, 1.0F) : null;
        Float thunderOverride = tag.contains(KEY_THUNDER_OVERRIDE)
                ? Mth.clamp(finiteOr(tag.getFloatOr(KEY_THUNDER_OVERRIDE, 0.0F), 0.0F), 0.0F, 1.0F) : null;
        // life_left 用 contains 而不是 getXxxOr：源线 :594 把「键不存在」与「键存在且为 0」区分开（-1 = 不限制）。
        int lifeTicksLeft = tag.contains(KEY_LIFE_LEFT) ? tag.getIntOr(KEY_LIFE_LEFT, 0) : LIFE_TICKS_UNLIMITED;
        return DataResult.success(new StormSaveEntry(
                id,
                profileId,
                embeddedProfile,
                typeOverride,
                stageTypeOverride,
                verticalMode,
                minY,
                maxY,
                x,
                z,
                radius,
                velocityX,
                velocityZ,
                tag.getBooleanOr(KEY_PINNED, false),
                tag.getBooleanOr(KEY_PINNED_BY_ANCHOR, false),
                tag.getBooleanOr(KEY_RADIUS_EXPLICIT, false),
                Math.max(0, tag.getIntOr(KEY_STAGE, 0)),
                stageTicksLeft,
                stageTicksTotal,
                rainIntensity,
                thunderIntensity,
                temperature,
                moisture,
                rainOverride,
                thunderOverride,
                tag.getBooleanOr(KEY_MANUAL, false),
                tag.getBooleanOr(KEY_DYING, false),
                Math.max(0, tag.getIntOr(KEY_DYING_LEFT, 0)),
                lifeTicksLeft,
                Math.max(0, tag.getIntOr(KEY_FAR_TICKS, 0)),
                tag.getLongOr(KEY_SPAWN, 0L),
                tag.getLongOr(KEY_SEED, 0L),
                tag.getLongOr(KEY_MERGE_IMMUNE_UNTIL, 0L),
                readAnchor(tag)));
    }

    /**
     * 写一条风暴存档，键名、键类型与「哪些键是条件写」逐行对应源线 {@code StormObject.save()}
     * （SRC {@code storm/StormObject.java} 的 {@code save()}）。两个 UUID 键走 {@link UUIDUtil#CODEC}，它在 NBT 下落成 4 元素
     * {@code IntArrayTag}，与 1.21.1 的 {@code CompoundTag#putUUID} 同形（取证见本类注释，比对结论记在 S-A 交付记录）。
     */
    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        tag.storeNullable(KEY_ID, UUIDUtil.CODEC, this.id);
        tag.putString(KEY_PROFILE, this.profileId == null ? "" : this.profileId.toString());
        if (this.embeddedProfile != null) {
            StormProfile.CODEC.encodeStart(NbtOps.INSTANCE, this.embeddedProfile)
                    .result().ifPresent(encoded -> tag.put(KEY_EMBEDDED_PROFILE, encoded));
        }
        if (this.typeOverride != null) {
            tag.putString(KEY_TYPE_OVERRIDE, this.typeOverride.toString());
        }
        if (this.stageTypeOverride != null) {
            tag.putString(KEY_STAGE_TYPE_OVERRIDE, this.stageTypeOverride.toString());
        }
        tag.putString(KEY_VERTICAL, this.verticalMode.getSerializedName());
        tag.putDouble(KEY_MIN_Y, this.minY);
        tag.putDouble(KEY_MAX_Y, this.maxY);
        tag.putDouble(KEY_X, this.x);
        tag.putDouble(KEY_Z, this.z);
        tag.putDouble(KEY_RADIUS, this.radius);
        tag.putDouble(KEY_VELOCITY_X, this.velocityX);
        tag.putDouble(KEY_VELOCITY_Z, this.velocityZ);
        tag.putBoolean(KEY_PINNED, this.pinnedVelocity);
        tag.putBoolean(KEY_PINNED_BY_ANCHOR, this.pinnedByAnchor);
        tag.putBoolean(KEY_RADIUS_EXPLICIT, this.radiusExplicit);
        tag.putInt(KEY_STAGE, this.stageIndex);
        tag.putDouble(KEY_STAGE_LEFT, this.stageTicksLeft);
        tag.putDouble(KEY_STAGE_TOTAL, this.stageTicksTotal);
        tag.putFloat(KEY_RAIN, this.rainIntensity);
        tag.putFloat(KEY_THUNDER, this.thunderIntensity);
        tag.putFloat(KEY_TEMPERATURE, this.temperature);
        tag.putFloat(KEY_MOISTURE, this.moisture);
        if (this.rainOverride != null) {
            tag.putFloat(KEY_RAIN_OVERRIDE, this.rainOverride);
        }
        if (this.thunderOverride != null) {
            tag.putFloat(KEY_THUNDER_OVERRIDE, this.thunderOverride);
        }
        tag.putBoolean(KEY_MANUAL, this.manual);
        tag.putBoolean(KEY_DYING, this.dying);
        tag.putInt(KEY_DYING_LEFT, this.dyingTicksLeft);
        tag.putInt(KEY_LIFE_LEFT, this.lifeTicksLeft);
        tag.putInt(KEY_FAR_TICKS, this.farTicks);
        tag.putLong(KEY_SPAWN, this.spawnGameTime);
        tag.putLong(KEY_SEED, this.seed);
        tag.putLong(KEY_MERGE_IMMUNE_UNTIL, this.mergeImmuneUntil);
        StormAnchor.Kind kind = this.anchor == null ? StormAnchor.Kind.NONE : this.anchor.kind();
        tag.putString(KEY_ANCHOR_KIND, kind.name());
        if (this.anchor instanceof StormAnchor.At at) {
            tag.putDouble(KEY_ANCHOR_X, at.pos().x);
            tag.putDouble(KEY_ANCHOR_Y, at.pos().y);
            tag.putDouble(KEY_ANCHOR_Z, at.pos().z);
        } else if (this.anchor instanceof StormAnchor.BlockEntity blockEntity) {
            tag.putLong(KEY_ANCHOR_BLOCK, blockEntity.pos().asLong());
        } else if (this.anchor instanceof StormAnchor.Entity entity) {
            tag.storeNullable(KEY_ANCHOR_ENTITY, UUIDUtil.CODEC, entity.id());
        }
        return tag;
    }

    /**
     * 锚点解析，对应源线 {@code StormObject.readAnchor(CompoundTag)}（SRC {@code storm/StormObject.java}）：
     * 未知或损坏的 {@code anchor_kind} 按「无锚点」处理，避免整条风暴读档失败。
     * {@code BLOCK_ENTITY} 需要 {@code anchor_block} 存在，{@code ENTITY} 需要 {@code anchor_entity} 可读，
     * 否则同样回落 {@link StormAnchor.None}（源线 {@code readAnchor(CompoundTag)} 的兜底分支）。
     */
    static StormAnchor readAnchor(CompoundTag tag) {
        StormAnchor.Kind kind;
        try {
            kind = StormAnchor.Kind.valueOf(tag.getStringOr(KEY_ANCHOR_KIND, ""));
        } catch (IllegalArgumentException unknownKind) {
            return StormAnchor.None.INSTANCE;
        }
        return switch (kind) {
            case POSITION -> new StormAnchor.At(new Vec3(
                    finiteOr(tag.getDoubleOr(KEY_ANCHOR_X, 0.0D), 0.0D),
                    finiteOr(tag.getDoubleOr(KEY_ANCHOR_Y, 0.0D), 0.0D),
                    finiteOr(tag.getDoubleOr(KEY_ANCHOR_Z, 0.0D), 0.0D)));
            case BLOCK_ENTITY -> tag.contains(KEY_ANCHOR_BLOCK)
                    ? new StormAnchor.BlockEntity(BlockPos.of(tag.getLongOr(KEY_ANCHOR_BLOCK, 0L)))
                    : StormAnchor.None.INSTANCE;
            case ENTITY -> {
                UUID anchorId = readUuid(tag, KEY_ANCHOR_ENTITY);
                yield anchorId != null ? new StormAnchor.Entity(anchorId) : StormAnchor.None.INSTANCE;
            }
            case NONE -> StormAnchor.None.INSTANCE;
        };
    }

    /** 读 UUID 键：26.3 的 {@link CompoundTag} 已无 {@code getUUID}/{@code hasUUID}，改走 {@link UUIDUtil#CODEC}。 */
    private static UUID readUuid(CompoundTag tag, String key) {
        return tag.read(key, UUIDUtil.CODEC).orElse(null);
    }

    /** 非有限值（NaN / ±Inf）归到回退值，逐字对应源线 {@code storm/StormObject.java} 的{@code finiteOr} 两个重载。 */
    private static double finiteOr(double value, double fallback) {
        return Double.isFinite(value) ? value : fallback;
    }

    /** 同上，float 版。 */
    private static float finiteOr(float value, float fallback) {
        return Float.isFinite(value) ? value : fallback;
    }

    /**
     * 是否为「可写回」条目：{@code profileId} 为空时 {@link StormData} 会跳过
     * （源线 {@code storm/StormData.java} 的 {@code save()} 对 {@code profileId == null} 的条目直接{@code continue}）。
     */
    boolean isWritable() {
        return this.profileId != null;
    }

    /** 可读的诊断串（不含坐标噪声），供日志与测试断言使用。 */
    @Override
    public String toString() {
        return "StormSaveEntry[" + this.id + " profile=" + this.profileId
                + " stage=" + this.stageIndex + " radius=" + this.radius
                + " manual=" + this.manual + " dying=" + this.dying + " anchor=" + this.anchor.kind() + "]";
    }
}
