package com.spectrum255.localizedrain.weather;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.animal.equine.SkeletonHorse;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/**
 * 统一的一次落雷：片模式与移动模式共用，避免两处各写一份陷阱概率。
 *
 * <p>行为基准＝源线 {@code weather/WeatherLightning}，语义不变（同一难度概率公式、同一避雷针跳过条件、
 * 同一「陷阱命中则只做视觉闪电」的耦合关系）。26.3 侧的对应物就是原版自己的那段实现
 * {@code net/minecraft/server/level/ServerLevel#tickThunder(LevelChunk)}（取证视图 [vp]，[mc] 同方法），逐点对得上：
 * <ul>
 *   <li>{@code getGameRules().get(GameRules.SPAWN_MOBS)}；源线的
 *       {@code getBoolean(GameRules.RULE_DOMOBSPAWNING)} 在 26.3 换成了类型化 gamerule
 *       （{@code net/minecraft/world/level/gamerules/GameRules} 里的 {@code Boolean} 规则常量表）；</li>
 *   <li>{@code random.nextDouble() < difficulty.getEffectiveDifficulty() * 0.01}（同方法内，未变）；</li>
 *   <li>避雷针判定用标签而不是单方块（同方法内的 {@code BlockTags.LIGHTNING_RODS} 判定）——见下；</li>
 *   <li>{@code EntityTypes.SKELETON_HORSE.create(this, EntitySpawnReason.EVENT)}
 *       与 {@code EntityTypes.LIGHTNING_BOLT.create(this, EntitySpawnReason.EVENT)}（同方法内两处生成点）：
 *       26.3 的 {@code EntityType.create} 不再接受单参数重载，必须显式给生成理由；这里取原版同站点用的
 *       {@code EVENT}，不引入新的生成理由语义；</li>
 *   <li>{@code horse.setPos(double, double, double)} 与 {@code bolt.snapTo(Vec3)}
 *       （{@code Entity} 上的 {@code setPos} 与 {@code snapTo}，取证视图 [vp]）：
 *       源线的 {@code Entity#moveTo(Vec3)} 在 26.3 已无该重载，原版改用的落位入口是 {@code Entity#snapTo(Vec3)}；</li>
 *   <li>{@code bolt.setVisualOnly(isTrap)}（{@code net/minecraft/world/entity/LightningBolt#setVisualOnly(boolean)}）。</li>
 * </ul>
 *
 * <p><b>避雷针判定面（差异台账 C-28，主管裁定）</b>：源线写 {@code Blocks.LIGHTNING_ROD} 单方块；
 * 26.3 原版自己按 {@code net/minecraft/tags/BlockTags#LIGHTNING_RODS} 判（它等于
 * {@code BlockItemTags#LIGHTNING_RODS.block()}，后者由 {@code BlockItemTagId.create("lightning_rods")} 得来），
 * 判定面从「避雷针这一个方块」扩到整族。本类跟随原版：第三方模组的避雷针方块只要进了该标签就同样跳过陷阱，
 * 与原版天气行为一致；这是有意记录的等价面放宽，不是随手改默认值。
 */
public final class WeatherLightning {
    private WeatherLightning() {}

    /**
     * 在指定位置生成闪电。<p>
     * 与原版 {@code ServerLevel#tickThunder} 一致：按难度概率 {@code effectiveDifficulty * 0.01} 生成骷髅马陷阱，
     * 命中时闪电只做视觉效果（{@code visualOnly}），不造成伤害；落点正下方是避雷针（标签判定）时跳过陷阱。
     */
    public static void strike(ServerLevel level, BlockPos pos, RandomSource random) {
        LightningBolt bolt = EntityTypes.LIGHTNING_BOLT.create(level, EntitySpawnReason.EVENT);
        if (bolt == null) {
            return;
        }
        bolt.snapTo(Vec3.atBottomCenterOf(pos));
        DifficultyInstance difficulty = level.getCurrentDifficultyAt(pos);
        boolean trap = level.getGameRules().get(GameRules.SPAWN_MOBS)
                && random.nextDouble() < difficulty.getEffectiveDifficulty() * 0.01D
                && !level.getBlockState(pos.below()).is(BlockTags.LIGHTNING_RODS);
        if (trap) {
            SkeletonHorse horse = EntityTypes.SKELETON_HORSE.create(level, EntitySpawnReason.EVENT);
            if (horse != null) {
                horse.setTrap(true);
                horse.setAge(0);
                horse.setPos(pos.getX(), pos.getY(), pos.getZ());
                level.addFreshEntity(horse);
            }
        }
        bolt.setVisualOnly(trap);
        level.addFreshEntity(bolt);
    }
}
