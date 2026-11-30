package com.delta.product.dto;

/** Public home navigation; child rows themselves belong to the category-tree endpoint. */
public record PublicCategorySummary(Long id, String name, String icon, Integer iconSize, boolean hasChildren) {}
