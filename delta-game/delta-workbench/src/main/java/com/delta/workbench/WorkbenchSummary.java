package com.delta.workbench;

import java.util.List;

public record WorkbenchSummary(List<WorkbenchCategory> categories, long pending, long urgent, long unread,
                               long handledToday, int systemUnread, long chatUnread, long pendingIdentityReviewCount,
                               long chatUnreadSessions) {
    public record WorkbenchCategory(String kind, String label, long pending, long urgent, long unread) {}

    // Categories already reflect the viewer's grants and the licensed tenant.
    static WorkbenchSummary fromCategories(List<WorkbenchCategory> categories, long handledToday,
                                           int systemUnread, long chatUnread, long chatUnreadSessions) {
        long pending = 0, urgent = 0, unread = 0, identityPending = 0;
        for (var category : categories) {
            pending += category.pending();
            urgent += category.urgent();
            unread += category.unread();
            if ("IDENTITY".equals(category.kind())) identityPending = category.pending();
        }
        return new WorkbenchSummary(categories, pending, urgent, unread, handledToday, systemUnread,
                chatUnread, identityPending, chatUnreadSessions);
    }
}
