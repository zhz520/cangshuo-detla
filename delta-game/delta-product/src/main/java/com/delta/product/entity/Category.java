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

    private Boolean iconRadiusEnabled;
    @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using = RadiusPixels.class)
    private Integer iconRadius;

    /** Reject fractional/out-of-range values on the JSON boundary rather than Jackson integer coercion. */
    public static final class RadiusPixels extends com.fasterxml.jackson.databind.JsonDeserializer<Integer> {
        @Override public Integer deserialize(com.fasterxml.jackson.core.JsonParser parser,
                com.fasterxml.jackson.databind.DeserializationContext context) throws java.io.IOException {
            if (!parser.hasToken(com.fasterxml.jackson.core.JsonToken.VALUE_NUMBER_INT))
                return context.reportInputMismatch(Integer.class, "图标圆角必须为整数");
            return parser.getIntValue();
        }
    }
    @TableField(exist = false)
    @com.fasterxml.jackson.annotation.JsonIgnore
    @lombok.Setter(lombok.AccessLevel.NONE)
    private boolean iconRadiusSupplied;

    public void setIconRadius(Integer radius) {
        this.iconRadius = radius;
        this.iconRadiusSupplied = true;
    }

    public void setIconSize(Integer size) {
        this.iconSize = size == null ? null : Math.max(24, Math.min(80, size));
    }
    @TableLogic
    private Integer deleted;
    @TableField(exist = false)
    private java.util.List<Category> children;
}
