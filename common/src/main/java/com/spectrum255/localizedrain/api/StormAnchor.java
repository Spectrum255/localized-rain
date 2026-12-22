package com.spectrum255.localizedrain.api;

import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * 风暴锚点：锚定后的风暴每 tick 跟随目标坐标，不再受风场/地形转向影响。
 *
 * <p>锚点只在运行时有效，不写入数据包 JSON；存档里保存的是风暴的锚定状态与目标坐标/id。
 * 目标丢失（方块实体被移除、实体死亡/卸载）时按配置 {@code anchorLostDissipates} 决定：
 * {@code false}（默认）解除锚定并交还风场，{@code true} 进入淡出。</p>
 *
 * @see StormSpawnSpec.Builder#anchor(StormAnchor)
 */
public sealed interface StormAnchor permits StormAnchor.None, StormAnchor.At,
        StormAnchor.BlockEntity, StormAnchor.Entity {

    Kind kind();

    /** 锚定类型；{@link #NONE} 表示普通随风风暴。 */
    enum Kind {
        NONE, POSITION, BLOCK_ENTITY, ENTITY
    }

    /** 不锚定。 */
    record None() implements StormAnchor {
        public static final None INSTANCE = new None();

        @Override
        public Kind kind() {
            return Kind.NONE;
        }
    }

    /** 固定在某个世界坐标（风暴中心对齐该点）。 */
    record At(Vec3 pos) implements StormAnchor {
        public At {
            pos = pos != null && Double.isFinite(pos.x) && Double.isFinite(pos.y) && Double.isFinite(pos.z)
                    ? pos : Vec3.ZERO;
        }

        @Override
        public Kind kind() {
            return Kind.POSITION;
        }
    }

    /** 跟随方块实体：每 tick 检查该位置仍有方块实体，位置取方块中心。 */
    record BlockEntity(BlockPos pos) implements StormAnchor {
        public BlockEntity {
            pos = pos == null ? BlockPos.ZERO : pos.immutable();
        }

        @Override
        public Kind kind() {
            return Kind.BLOCK_ENTITY;
        }
    }

    /** 跟随实体：每 tick 按 UUID 查找存活实体，位置取实体脚下坐标。 */
    record Entity(UUID id) implements StormAnchor {
        public Entity {
            if (id == null) {
                throw new IllegalArgumentException("storm anchor entity id must not be null");
            }
        }

        @Override
        public Kind kind() {
            return Kind.ENTITY;
        }
    }
}
