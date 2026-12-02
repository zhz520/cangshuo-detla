package com.delta.common.domain;

/** Active primary or accepted participant; an order consumes at most one slot per player. */
public final class OrderCapacity {
    private OrderCapacity() {}
    public static final String KEY = "order.max_active_per_player";
    public static final String DEFAULT = "3";
    public static int limit(String configured) {
        try {
            int limit = Integer.parseInt(configured);
            return limit > 0 ? limit : 3;
        } catch (NumberFormatException e) { return 3; }
    }
    public static final String COUNT_FOR_PLAYER =
            "(SELECT COUNT(*) FROM `order` o WHERE o.status IN ('ASSIGNED','ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS') " +
            "AND (o.player_id=p.id OR EXISTS (SELECT 1 FROM order_player op WHERE op.order_id=o.id " +
            "AND op.player_id=p.id AND op.role='TEAMMATE' AND op.status='ACCEPTED')))";
}
