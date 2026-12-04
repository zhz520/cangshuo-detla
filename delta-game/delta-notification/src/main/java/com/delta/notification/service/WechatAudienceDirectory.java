package com.delta.notification.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.delta.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static com.delta.notification.service.WechatOperationValues.parse;
import static com.delta.notification.service.WechatOperationValues.requireSuccess;
import static com.delta.notification.service.WechatOperationValues.text;
import static com.delta.notification.service.WechatOperationValues.truncate;

@RequiredArgsConstructor
final class WechatAudienceDirectory {
    private static final int FAN_SYNC_LIMIT = 500;
    private static final int WECHAT_FAN_BATCH_SIZE = 100;
    private static final int FAN_LIST_PAGE_LIMIT = 10;
    private final JdbcTemplate jdbc;
    private final WechatAccountService accounts;

    List<Map<String, Object>> fans(String accountId) {
        accounts.accountSummary(accountId);
        return jdbc.query("SELECT openid,nickname,avatar,subscribed,tags_json,last_sync_at FROM wechat_fan WHERE account_id=? ORDER BY last_sync_at DESC LIMIT 500",
                (rs, n) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("openid", mask(rs.getString("openid")));
                    row.put("nickname", rs.getString("nickname"));
                    row.put("avatar", rs.getString("avatar"));
                    row.put("subscribed", rs.getInt("subscribed") == 1);
                    row.put("tags", parse(rs.getString("tags_json"), new JSONArray()));
                    row.put("lastSyncAt", rs.getTimestamp("last_sync_at"));
                    return row;
                }, accountId);
    }

    // 按公众号分批取回粉丝资料，只接收本批请求中的成员；远端批次全成功后才开始落库。
    Map<String, Object> syncFans(String accountId) throws Exception {
        accounts.accountSummary(accountId);
        List<String> openids = collectFollowerIds(accountId);
        Map<String, Map<String, Object>> found = new LinkedHashMap<>();
        for (int offset = 0; offset < openids.size(); offset += WECHAT_FAN_BATCH_SIZE) {
            List<String> chunk = openids.subList(offset, Math.min(offset + WECHAT_FAN_BATCH_SIZE, openids.size()));
            Set<String> requested = new HashSet<>(chunk);
            List<Map<String, String>> batch = chunk.stream()
                    .map(openid -> Map.of("openid", openid, "lang", "zh_CN")).toList();
            JSONObject users = accounts.apiPost(accountId, "/cgi-bin/user/info/batchget", Map.of("user_list", batch));
            requireSuccess(users, "读取公众号粉丝资料失败");
            JSONArray list = users.getJSONArray("user_info_list");
            if (list != null) for (Object raw : list) {
                JSONObject user = raw instanceof JSONObject object ? object : JSON.parseObject(JSON.toJSONString(raw));
                String openid = user.getString("openid");
                if (!requested.contains(openid)) continue;
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("nickname", truncate(user.getString("nickname"), 128));
                row.put("avatar", truncate(user.getString("headimgurl"), 512));
                row.put("subscribed", user.getIntValue("subscribe") == 1 ? 1 : 0);
                row.put("tags", user.getJSONArray("tagid_list") == null ? new JSONArray() : user.getJSONArray("tagid_list"));
                found.put(openid, row);
            }
        }
        for (var entry : found.entrySet()) {
            jdbc.update("INSERT INTO wechat_fan(account_id,openid,nickname,avatar,subscribed,tags_json,last_sync_at) VALUES(?,?,?,?,?,?,CURRENT_TIMESTAMP) " +
                            "ON DUPLICATE KEY UPDATE nickname=VALUES(nickname),avatar=VALUES(avatar),subscribed=VALUES(subscribed),tags_json=VALUES(tags_json),last_sync_at=CURRENT_TIMESTAMP",
                    accountId, entry.getKey(), entry.getValue().get("nickname"), entry.getValue().get("avatar"), entry.getValue().get("subscribed"),
                    JSON.toJSONString(entry.getValue().get("tags")));
        }
        return Map.of("synced", found.size(), "total", found.size());
    }

    private List<String> collectFollowerIds(String accountId) throws Exception {
        Set<String> distinct = new LinkedHashSet<>();
        Set<String> seenCursors = new HashSet<>();
        String next = "";
        for (int page = 0; page < FAN_LIST_PAGE_LIMIT && distinct.size() < FAN_SYNC_LIMIT; page++) {
            String path = "/cgi-bin/user/get" + (next.isBlank() ? "" : "?next_openid=" + URLEncoder.encode(next, StandardCharsets.UTF_8));
            JSONObject result = accounts.apiGet(accountId, path);
            requireSuccess(result, "同步公众号粉丝失败");
            JSONObject data = result.getJSONObject("data");
            JSONArray openids = data == null ? null : data.getJSONArray("openid");
            if (openids == null || openids.isEmpty()) break;
            for (Object raw : openids) {
                if (raw instanceof String openid && openid.matches("[A-Za-z0-9_-]{10,128}")) distinct.add(openid);
                if (distinct.size() == FAN_SYNC_LIMIT) break;
            }
            next = result.getString("next_openid");
            if (next == null || next.isBlank() || !seenCursors.add(next)) break;
        }
        return new ArrayList<>(distinct);
    }

    List<Map<String, Object>> tags(String accountId) {
        accounts.accountSummary(accountId);
        return jdbc.query("SELECT tag_id,name,fan_count,synced_at FROM wechat_tag WHERE account_id=? ORDER BY name",
                (rs, n) -> Map.of("tagId", rs.getLong("tag_id"), "name", rs.getString("name"),
                        "fanCount", rs.getInt("fan_count"), "syncedAt", rs.getTimestamp("synced_at")), accountId);
    }

    List<Map<String, Object>> syncTags(String accountId) throws Exception {
        accounts.accountSummary(accountId);
        JSONObject response = accounts.apiGet(accountId, "/cgi-bin/tags/get");
        requireSuccess(response, "同步公众号标签失败");
        JSONArray items = response.getJSONArray("tags");
        jdbc.update("DELETE FROM wechat_tag WHERE account_id=?", accountId);
        if (items != null) for (Object raw : items) {
            JSONObject item = raw instanceof JSONObject object ? object : JSON.parseObject(JSON.toJSONString(raw));
            String name = text(item.getString("name"));
            if (name.isBlank()) continue;
            jdbc.update("INSERT INTO wechat_tag(account_id,tag_id,name,fan_count) VALUES(?,?,?,?) " +
                            "ON DUPLICATE KEY UPDATE name=VALUES(name),fan_count=VALUES(fan_count),synced_at=CURRENT_TIMESTAMP",
                    accountId, item.getLongValue("id"), truncate(name, 80), item.getIntValue("count"));
        }
        return tags(accountId);
    }

    Map<String, Object> saveTag(String accountId, Long tagId, String name) throws Exception {
        accounts.accountSummary(accountId);
        name = text(name);
        if (name.isBlank() || name.length() > 30) throw new BusinessException(400, "标签名称需要 1 至 30 个字符");
        JSONObject tag = new JSONObject(); tag.put("name", name);
        if (tagId != null) tag.put("id", tagId);
        JSONObject response = accounts.apiPost(accountId, tagId == null ? "/cgi-bin/tags/create" : "/cgi-bin/tags/update", Map.of("tag", tag));
        requireSuccess(response, tagId == null ? "创建公众号标签失败" : "更新公众号标签失败");
        if (tagId == null) tagId = response.getJSONObject("tag").getLong("id");
        jdbc.update("INSERT INTO wechat_tag(account_id,tag_id,name,fan_count) VALUES(?,?,?,0) " +
                        "ON DUPLICATE KEY UPDATE name=VALUES(name),synced_at=CURRENT_TIMESTAMP",
                accountId, tagId, name);
        Long savedTagId = tagId;
        return tags(accountId).stream().filter(row -> Objects.equals(savedTagId, row.get("tagId"))).findFirst().orElseThrow();
    }

    void deleteTag(String accountId, long tagId) throws Exception {
        JSONObject response = accounts.apiPost(accountId, "/cgi-bin/tags/delete", Map.of("tag", Map.of("id", tagId)));
        requireSuccess(response, "删除公众号标签失败");
        jdbc.update("DELETE FROM wechat_tag WHERE account_id=? AND tag_id=?", accountId, tagId);
    }

    void batchTagFans(String accountId, long tagId, List<String> openids) throws Exception {
        if (openids == null || openids.isEmpty() || openids.size() > 1000) throw new BusinessException(400, "请选择 1 至 1000 个粉丝");
        for (String openid : openids) if (openid == null || !openid.matches("[A-Za-z0-9_-]{10,128}")) throw new BusinessException(400, "粉丝 OpenID 格式不正确");
        JSONObject response = accounts.apiPost(accountId, "/cgi-bin/tags/members/batchtagging",
                Map.of("openid_list", openids, "tagid", tagId));
        requireSuccess(response, "批量打标签失败");
    }

    private static String mask(String openid) { return openid == null || openid.length() < 10 ? "***" : openid.substring(0, 4) + "***" + openid.substring(openid.length() - 4); }
}
