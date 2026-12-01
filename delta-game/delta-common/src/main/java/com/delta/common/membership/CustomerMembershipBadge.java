package com.delta.common.membership;

/** Common display shape for responses which have both staff and player readers. */
public sealed interface CustomerMembershipBadge permits CustomerMembership, CustomerMembership.PlayerBadge {
    String name();
    int rank();
    String iconKey();
    String iconUrl();
    Integer iconSize();
}
