package com.delta.product.service;

import com.delta.common.exception.BusinessException;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** 商品附加服务加价项：公开接口仅返回启用项，建单按服务端启用的商品归属项核算价格。 */
@Service
@RequiredArgsConstructor
public class ProductAddonService {
    private static final String ROWS = "SELECT id,name,price,description,sort_order,enabled,revision FROM product_addon WHERE product_id=?";
    private final JdbcTemplate jdbc;

    public record Addon(long id, String name, BigDecimal price, String description, int sortOrder, boolean enabled, long revision) {}
    public record PublishedAddon(long id, String name, BigDecimal price, String description, int sortOrder) {}
    public record SaveAddon(
            @Positive Long id,
            @Positive Long revision,
            @NotBlank @Size(max = 80) String name,
            @NotNull @DecimalMin("0.00") @DecimalMax("100000.00") @Digits(integer = 6, fraction = 2) BigDecimal price,
            @Size(max = 200) String description,
            @Min(0) @Max(9999) Integer sortOrder,
            @NotNull Boolean enabled) {}

    public List<Addon> manage(long productId) {
        requireProduct(productId, false);
        return rows(productId, false);
    }

    public List<PublishedAddon> published(long productId) {
        if (requireProduct(productId, false) != 1) throw new BusinessException(404, "商品不存在或已下架");
        try {
            return rows(productId, false).stream()
                    .filter(Addon::enabled)
                    .map(a -> new PublishedAddon(a.id, a.name, a.price, a.description, a.sortOrder))
                    .toList();
        } catch (DataAccessException e) {
            return List.of();
        }
    }

    public List<Addon> purchasable(long productId, List<Long> addonIds) {
        if (addonIds == null || addonIds.isEmpty()) return List.of();
        LinkedHashSet<Long> unique = new LinkedHashSet<>();
        for (Long id : addonIds) {
            if (id == null || id <= 0) throw new BusinessException(400, "请选择有效的附加服务");
            unique.add(id);
        }
        if (unique.size() > 20) throw new BusinessException(400, "单笔订单最多选择 20 项附加服务");
        List<Addon> found = new NamedParameterJdbcTemplate(jdbc).query(
                "SELECT id,name,price,description,sort_order,enabled,revision FROM product_addon " +
                        "WHERE product_id=:pid AND enabled=TRUE AND id IN (:ids) ORDER BY sort_order ASC, id ASC",
                Map.of("pid", productId, "ids", unique),
                (rs, i) -> new Addon(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getBigDecimal("price"),
                        rs.getString("description"),
                        rs.getInt("sort_order"),
                        rs.getBoolean("enabled"),
                        rs.getLong("revision")));
        if (found.size() != unique.size()) {
            throw new BusinessException(409, "所选附加服务已下架或不可用，请重新确认");
        }
        return found;
    }

    @Transactional(rollbackFor = Exception.class)
    public void save(long productId, SaveAddon input) {
        requireProduct(productId, true);
        String name = input.name.strip();
        String description = input.description == null ? "" : input.description.strip();
        int sortOrder = input.sortOrder == null ? 0 : input.sortOrder;
        try {
            if (input.id == null) {
                if (input.revision != null) throw new BusinessException(400, "新附加服务不能指定版本");
                if (rows(productId, true).size() >= 30) throw new BusinessException(400, "每件商品最多 30 项附加服务");
                jdbc.update(
                        "INSERT INTO product_addon(product_id,name,price,description,sort_order,enabled) VALUES(?,?,?,?,?,?)",
                        productId, name, input.price, description, sortOrder, input.enabled);
                return;
            }
            if (input.revision == null) throw new BusinessException(400, "附加服务版本缺失，请刷新");
            int updated = jdbc.update(
                    "UPDATE product_addon SET name=?,price=?,description=?,sort_order=?,enabled=?,revision=revision+1 " +
                            "WHERE id=? AND product_id=? AND revision=?",
                    name, input.price, description, sortOrder, input.enabled, input.id, productId, input.revision);
            if (updated == 0) throw new BusinessException(409, "附加服务已被其他人修改，请刷新后重试");
        } catch (DuplicateKeyException e) {
            throw new BusinessException(409, "同一商品下附加服务名称不能重复");
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(long productId, long addonId) {
        requireProduct(productId, true);
        int deleted = jdbc.update("DELETE FROM product_addon WHERE id=? AND product_id=?", addonId, productId);
        if (deleted == 0) throw new BusinessException(404, "附加服务不存在");
    }

    private List<Addon> rows(long productId, boolean lock) {
        return jdbc.query(ROWS + " ORDER BY sort_order ASC, id ASC" + (lock ? " FOR UPDATE" : ""),
                (rs, i) -> new Addon(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getBigDecimal("price"),
                        rs.getString("description"),
                        rs.getInt("sort_order"),
                        rs.getBoolean("enabled"),
                        rs.getLong("revision")),
                productId);
    }

    private int requireProduct(long productId, boolean lock) {
        if (productId <= 0) throw new BusinessException(400, "商品无效");
        var list = jdbc.queryForList(
                "SELECT status FROM product WHERE id=? AND deleted=0" + (lock ? " FOR UPDATE" : ""),
                Integer.class, productId);
        if (list.isEmpty()) throw new BusinessException(404, "商品不存在");
        return list.get(0);
    }
}
