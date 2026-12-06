package com.delta.product.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.delta.common.domain.BaseEntity;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.math.BigDecimal;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName("product")
public class Product extends BaseEntity {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long categoryId;
    private String name;
    private String subtitle;
    private String description;
    /** 详情页「服务内容」短说明，纯文本。 */
    private String serviceContent;
    private String serviceDuration;
    private String serviceMethod;
    private String serviceNotice;

    /** 详情页「详情与须知」富文本。 */
    private String detail;
    private String coverImage;
    private String images;
    /** Detail-only media configuration; null inherits the site. */
    private String detailMedia;
    /** Preview card configuration; null inherits the site. */
    private String cardMedia;
    private BigDecimal price;
    private String preOrderNotice;
    @JsonIgnore
    @TableField(exist = false)
    private boolean preOrderNoticeSpecified;

    @JsonSetter("preOrderNotice")
    public void setPreOrderNotice(String html) {
        this.preOrderNotice = html;
        this.preOrderNoticeSpecified = true;
    }

    private Integer minOrderQuantity;
    private Integer maxOrderQuantity;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer virtualSales;
    private Boolean showSales;
    private Boolean priceHikeEnabled;
    private Integer priceHikeStepSales;
    private BigDecimal priceHikeAmount;
    private BigDecimal priceHikeCap;
    private Boolean luckyWheelEnabled;
    private Long luckyWheelId;

    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @TableField(exist = false)
    private String noticeRevision;
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @TableField(exist = false)
    private Long displaySales;
    /** Current unit price before player, membership and coupon adjustments; null if no SKU is saleable. */
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @TableField(exist = false)
    private BigDecimal currentPrice;
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @TableField(exist = false)
    private Long effectiveSales;
    @TableField(exist=false)
    private Boolean skuRequired;
    @TableField(exist=false)
    private BigDecimal skuStartingPrice;
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @TableField(exist = false)
    private java.util.List<com.delta.product.service.ProductAddonService.PublishedAddon> addons;
    private Integer status;
    private Integer sortOrder;
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Integer salesCount;
    private Integer isRecommend;
    /** 所属热门推荐分类（isRecommend=1 时可选），为空则仅按 isRecommend 展示在「全部」 */
    private Long recommendCategoryId;
    /** 商品平均评分，仅由评价事务重算。 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private BigDecimal avgRating;
    /** 评价数量，仅由评价事务重算。 */
    @TableField(updateStrategy = FieldStrategy.NEVER)
    private Integer reviewCount;
    /** 商品级抽佣比例(0~1)，为null则使用系统默认 */
    private java.math.BigDecimal commissionRate;
    /** 每人限购类型（0-不限购 1-永久限购一次 2-7天限购一次 3-1个月限购一次 4-24小时限购一次） */
    private Integer perUserLimitType;
    /** 是否开启每人限购（兼容旧字段，保存时自动同步） */
    private Integer perUserLimitEnabled;
    /** 每个用户最多可购买次数（兼容旧字段，保存时自动同步为 1） */
    private Integer perUserLimitCount;
    @TableLogic
    private Integer deleted;
}
