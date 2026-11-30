package com.delta.notification.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.delta.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

import static com.delta.notification.service.WechatOperationValues.requireSuccess;
import static com.delta.notification.service.WechatOperationValues.text;
import static com.delta.notification.service.WechatOperationValues.truncate;

@RequiredArgsConstructor
final class WechatMaterialLibrary {
    private final JdbcTemplate jdbc;
    private final WechatAccountService accounts;

    List<Map<String, Object>> materials(String accountId, String type) {
        accounts.accountSummary(accountId);
        String normalized = Set.of("image", "voice", "video", "news").contains(text(type).toLowerCase(Locale.ROOT)) ? text(type).toLowerCase(Locale.ROOT) : null;
        return jdbc.query("SELECT media_id,material_type,name,url,update_time FROM wechat_material WHERE account_id=?" +
                        (normalized == null ? "" : " AND material_type=?") + " ORDER BY update_time DESC LIMIT 500",
                (rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("mediaId", rs.getString("media_id")); row.put("type", rs.getString("material_type"));
                    row.put("name", rs.getString("name")); row.put("url", rs.getString("url")); row.put("updateTime", rs.getTimestamp("update_time"));
                    return row;
                }, normalized == null ? new Object[]{accountId} : new Object[]{accountId, normalized});
    }

    Map<String, Object> syncMaterials(String accountId, String type) throws Exception {
        String normalized = Set.of("image", "voice", "video", "news").contains(text(type).toLowerCase(Locale.ROOT)) ? text(type).toLowerCase(Locale.ROOT) : "image";
        int offset = 0, synced = 0;
        for (int page = 0; page < 10; page++) {
            JSONObject response = accounts.apiPost(accountId, "/cgi-bin/material/batchget_material",
                    Map.of("type", normalized, "offset", offset, "count", 20));
            requireSuccess(response, "同步公众号素材失败");
            JSONArray items = response.getJSONArray("item");
            if (items == null || items.isEmpty()) break;
            for (Object raw : items) {
                JSONObject item = raw instanceof JSONObject object ? object : JSON.parseObject(JSON.toJSONString(raw));
                String mediaId = item.getString("media_id");
                if (mediaId == null || mediaId.isBlank()) continue;
                String url = item.getString("url");
                if (url == null && item.getJSONArray("news_item") != null && !item.getJSONArray("news_item").isEmpty())
                    url = item.getJSONArray("news_item").getJSONObject(0).getString("thumb_url");
                long epoch = item.getLongValue("update_time");
                LocalDateTime updated = epoch > 0 ? LocalDateTime.ofInstant(Instant.ofEpochSecond(epoch), ZoneId.systemDefault()) : null;
                jdbc.update("INSERT INTO wechat_material(account_id,media_id,material_type,name,url,update_time) VALUES(?,?,?,?,?,?) " +
                                "ON DUPLICATE KEY UPDATE name=VALUES(name),url=VALUES(url),update_time=VALUES(update_time)",
                        accountId, mediaId, normalized, truncate(item.getString("name"), 200), truncate(url, 1024), updated);
                synced++;
            }
            offset += items.size();
            if (offset >= response.getIntValue("total_count")) break;
        }
        return Map.of("synced", synced, "type", normalized);
    }

    Map<String, Object> uploadMaterial(String accountId, String type, String filename, String contentType, byte[] bytes) throws Exception {
        String normalized = text(type).toLowerCase(Locale.ROOT);
        JSONObject response = accounts.uploadMaterial(accountId, normalized, filename, contentType, bytes);
        requireSuccess(response, "上传公众号素材失败");
        String mediaId = response.getString("media_id");
        if (mediaId == null || mediaId.isBlank()) throw new BusinessException(502, "微信未返回素材 Media ID");
        String url = response.getString("url");
        jdbc.update("INSERT INTO wechat_material(account_id,media_id,material_type,name,url,update_time) VALUES(?,?,?,?,?,CURRENT_TIMESTAMP) " +
                        "ON DUPLICATE KEY UPDATE name=VALUES(name),url=VALUES(url),update_time=CURRENT_TIMESTAMP",
                accountId, mediaId, normalized, truncate(filename, 200), truncate(url, 1024));
        return materials(accountId, normalized).stream().filter(row -> mediaId.equals(row.get("mediaId"))).findFirst().orElseThrow();
    }
}
