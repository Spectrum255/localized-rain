package com.spectrum255.localizedrain.api;

import java.util.Optional;
import java.util.UUID;

/**
 * 不可变的锚点快照，随 {@link StormSnapshot} 提供给事件与查询 API。
 *
 * @param kind   锚定类型
 * @param x      锚点当前解析到的 x（未锚定时为 0）
 * @param y      锚点当前解析到的 y
 * @param z      锚点当前解析到的 z
 * @param entity 实体锚点的 UUID；其它类型为空
 */
public record StormAnchorView(StormAnchor.Kind kind, double x, double y, double z,
                              Optional<UUID> entity) {

    public static final StormAnchorView NONE =
            new StormAnchorView(StormAnchor.Kind.NONE, 0.0D, 0.0D, 0.0D, Optional.empty());

    public StormAnchorView {
        kind = kind == null ? StormAnchor.Kind.NONE : kind;
        entity = entity == null ? Optional.empty() : entity;
    }

    public boolean anchored() {
        return this.kind != StormAnchor.Kind.NONE;
    }

    /** 由运行时锚点构造快照；坐标是风暴当前解析到的锚点位置。 */
    public static StormAnchorView of(StormAnchor anchor, double x, double y, double z) {
        if (anchor == null || anchor.kind() == StormAnchor.Kind.NONE) {
            return NONE;
        }
        Optional<UUID> entity = anchor instanceof StormAnchor.Entity following
                ? Optional.of(following.id()) : Optional.empty();
        return new StormAnchorView(anchor.kind(), x, y, z, entity);
    }
}
