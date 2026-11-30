package com.delta.product.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.delta.common.domain.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("category")
public class Category extends BaseEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private String icon;
    private Integer sortOrder;
    private Integer status;
    private Long parentId;
    /** 用户端分类图标边长（CSS px）；新增时的数据库默认值为 56。 */
    private Integer iconSize;

    public void setIconSize(Integer size) {
        this.iconSize = size == null ? null : Math.max(24, Math.min(80, size));
    }
    @TableLogic
    private Integer deleted;
    @TableField(exist = false)
    private java.util.List<Category> children;
}
