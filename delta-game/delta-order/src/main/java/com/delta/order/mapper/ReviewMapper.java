package com.delta.order.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.order.dto.AdminReviewFilter;
import com.delta.order.dto.PublicReviewRow;
import com.delta.order.dto.ReviewView;
import com.delta.order.entity.Review;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.util.List;

@Mapper
public interface ReviewMapper extends BaseMapper<Review> {
    @Select("""
            <script>
            SELECT r.id,r.rating,r.content,r.images,r.created_at,r.anonymous,
                   u.id AS public_user_id,
                   CASE WHEN r.anonymous=0 THEN COALESCE(r.display_nickname,u.nickname) END AS user_nickname,
                   u.avatar AS user_avatar,COALESCE(p.name,o.product_name) AS product_name
            FROM review r
            LEFT JOIN `user` u ON r.anonymous=0 AND u.id=r.user_id AND u.status=1 AND u.deleted=0
                               AND COALESCE(u.is_guest,0)=0
            LEFT JOIN product p ON p.id=r.product_id AND p.deleted=0
            LEFT JOIN `order` o ON r.anonymous=0 AND o.id=r.order_id
            WHERE r.deleted=0
            <if test='playerId != null'>AND r.player_id=#{playerId}</if>
            <if test='productId != null'>AND r.product_id=#{productId}</if>
            ORDER BY r.created_at DESC,r.id DESC
            </script>
            """)
    Page<PublicReviewRow> selectPublic(Page<PublicReviewRow> page, @Param("playerId") Long playerId,
                                      @Param("productId") Long productId);

    @Select("""
            <script>
            SELECT r.id, CASE WHEN r.order_id &gt; 0 THEN r.order_id END AS order_id,
                   NULLIF(r.user_id,0) AS user_id,r.product_id,r.player_id,pl.nickname AS player_name,
                   r.rating,r.content,r.images,r.created_at,r.display_nickname,r.anonymous,
                   COALESCE(r.display_nickname,u.nickname) AS user_nickname,u.avatar AS user_avatar,
                   COALESCE(p.name,o.product_name) AS product_name
            FROM review r
            LEFT JOIN `user` u ON u.id=r.user_id AND u.deleted=0
            LEFT JOIN player pl ON pl.id=r.player_id
            LEFT JOIN product p ON p.id=r.product_id
            LEFT JOIN `order` o ON o.id=r.order_id
            WHERE r.deleted=0
            <if test='f.playerId != null'>AND r.player_id=#{f.playerId}</if>
            <if test='f.productId != null'>AND r.product_id=#{f.productId}</if>
            <if test='f.rating != null'>AND r.rating=#{f.rating}</if>
            <if test='f.anonymous != null'>AND r.anonymous=#{f.anonymous}</if>
            <if test='f.startTime != null'>AND r.created_at &gt;= #{f.startTime}</if>
            <if test='f.endTime != null'>AND r.created_at &lt;= #{f.endTime}</if>
            <if test='keyword != null'>
              AND (r.content LIKE #{keyword} ESCAPE '!' OR r.display_nickname LIKE #{keyword} ESCAPE '!'
                   OR u.nickname LIKE #{keyword} ESCAPE '!' OR pl.nickname LIKE #{keyword} ESCAPE '!'
                   OR COALESCE(p.name,o.product_name) LIKE #{keyword} ESCAPE '!')
            </if>
            ORDER BY r.created_at DESC,r.id DESC
            </script>
            """)
    Page<ReviewView> selectViews(Page<ReviewView> page, @Param("f") AdminReviewFilter filter,
                                 @Param("keyword") String keyword);

    @Select("""
            SELECT id, name AS name
            FROM product WHERE deleted=0
              AND (#{keyword} IS NULL OR name LIKE #{keyword} ESCAPE '!' OR id=#{id})
            ORDER BY id DESC LIMIT 20
            """)
    List<ReferenceRow> productReferences(@Param("keyword") String keyword, @Param("id") Long id);

    @Select("""
            SELECT id, nickname AS name
            FROM player WHERE deleted=0
              AND (#{keyword} IS NULL OR nickname LIKE #{keyword} ESCAPE '!' OR id=#{id})
            ORDER BY id DESC LIMIT 20
            """)
    List<ReferenceRow> playerReferences(@Param("keyword") String keyword, @Param("id") Long id);

    @Select("""
            SELECT id, nickname AS name
            FROM `user` WHERE deleted=0 AND status=1 AND COALESCE(is_guest,0)=0
              AND (#{keyword} IS NULL OR nickname LIKE #{keyword} ESCAPE '!' OR id=#{id})
            ORDER BY id DESC LIMIT 20
            """)
    List<ReferenceRow> userReferences(@Param("keyword") String keyword, @Param("id") Long id);

    @Select("SELECT id FROM `user` WHERE id=#{id} AND status=1 AND deleted=0 AND COALESCE(is_guest,0)=0")
    Long findCustomer(long id);

    @Select("SELECT config_value FROM sys_config WHERE config_key='site_logo'")
    String siteLogo();

    @Select("SELECT deleted FROM product WHERE id=#{id} FOR UPDATE")
    Integer lockProduct(long id);

    @Select("SELECT deleted FROM player WHERE id=#{id} FOR UPDATE")
    Integer lockPlayer(long id);

    @Select("SELECT COALESCE(AVG(rating),0) AS average,COUNT(*) AS review_count "
            + "FROM review WHERE product_id=#{id} AND deleted=0")
    RatingStats productStats(long id);

    @Select("SELECT COALESCE(AVG(rating),0) AS average,COUNT(*) AS review_count "
            + "FROM review WHERE player_id=#{id} AND deleted=0")
    RatingStats playerStats(long id);

    @Update("UPDATE product SET avg_rating=#{s.average},review_count=#{s.reviewCount} WHERE id=#{id}")
    void writeProductStats(@Param("id") long id, @Param("s") RatingStats stats);

    @Update("UPDATE player SET avg_rating=#{s.average},review_count=#{s.reviewCount} WHERE id=#{id}")
    void writePlayerStats(@Param("id") long id, @Param("s") RatingStats stats);

    @Insert("""
            INSERT INTO operation_log(module,operation,operator_type,operator_id,target_type,target_id)
            VALUES('review',#{operation},#{operatorType},#{operatorId},'review',#{reviewId})
            """)
    int recordStaffAction(@Param("operation") String operation, @Param("operatorType") String operatorType,
                          @Param("operatorId") long operatorId, @Param("reviewId") long reviewId);

    // 1.28.1 could publish the author after rollback unless the old consent receipt is revoked.
    @Update("""
            UPDATE operation_log SET operation='REVOKED_AUTHOR'
            WHERE module='review-privacy' AND operation='PUBLISH_AUTHOR'
              AND target_type='review' AND target_id=#{id}
            """)
    void revokeLegacyAuthorReceipt(long id);

    record ReferenceRow(long id, String name) {}

    record RatingStats(BigDecimal average, int reviewCount) {}
}
