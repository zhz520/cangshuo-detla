package com.delta.product.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.delta.product.dto.PublicCategorySummary;
import com.delta.product.entity.Category;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.util.List;

@Mapper
public interface CategoryMapper extends BaseMapper<Category> {
    @Select("""
            SELECT c.id, c.name, c.icon, c.icon_size, c.icon_radius_enabled, c.icon_radius,
                   (children.parent_id IS NOT NULL) AS has_children
            FROM category c
            LEFT JOIN (SELECT DISTINCT parent_id FROM category
                       WHERE parent_id > 0 AND status = 1 AND deleted = 0) children ON children.parent_id = c.id
            WHERE (c.parent_id IS NULL OR c.parent_id = 0) AND c.status = 1 AND c.deleted = 0
            ORDER BY c.sort_order, c.id
            """)
    List<PublicCategorySummary> selectPublicRoots();
}
