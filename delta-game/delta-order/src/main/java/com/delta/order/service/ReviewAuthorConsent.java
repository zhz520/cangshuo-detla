package com.delta.order.service;

/** Existing transaction-backed audit storage; absence of matching consent is always private. */
public final class ReviewAuthorConsent {
    private ReviewAuthorConsent() {}

    public static final String RECORD_SQL = """
            INSERT INTO operation_log(module,operation,operator_type,operator_id,target_type,target_id,created_at)
            VALUES('review-privacy','PUBLISH_AUTHOR','USER',?,'review',?,?)
            """;

    // Both callers alias the review as r. A different actor's receipt cannot authorize this review.
    public static final String MATCH = """
            EXISTS (SELECT 1 FROM operation_log consent
                    WHERE consent.module='review-privacy' AND consent.operation='PUBLISH_AUTHOR'
                      AND consent.operator_type='USER' AND consent.operator_id=r.user_id
                      AND consent.target_type='review' AND consent.target_id=r.id
                      AND consent.created_at=r.created_at)
            """;
}
