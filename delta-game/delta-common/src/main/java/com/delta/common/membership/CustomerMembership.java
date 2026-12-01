package com.delta.common.membership;

import java.math.BigDecimal;

/** Staff view of the customer's current tier, not an order pricing snapshot. */
public record CustomerMembership(String code, String name, BigDecimal minSpend, BigDecimal discountRate,
                                 int rank, String iconKey, String iconUrl, Integer iconSize)
        implements CustomerMembershipBadge {
    public PlayerBadge forPlayer() {
        return new PlayerBadge(name, rank, iconKey, iconUrl, iconSize);
    }

    public PublicBadge forPublic() {
        return new PublicBadge(code, name, rank, iconKey, iconUrl, iconSize);
    }

    /** Public display only: no customer data, spend thresholds or prices. */
    public record PublicBadge(String code, String name, int rank, String iconKey, String iconUrl, Integer iconSize) {}

    /** Intentionally does not carry thresholds, discount rates or customer identifiers. */
    public record PlayerBadge(String name, int rank, String iconKey, String iconUrl, Integer iconSize)
            implements CustomerMembershipBadge {}
}
