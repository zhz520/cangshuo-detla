package com.delta.order.dto;

/** Minimal staff picker projection; never returns contact or account data. */
public record AdminReviewReference(String id, String name) {}
