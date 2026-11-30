package com.delta.notification.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.delta.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/** A catalogue used to decide whether to add a template must be complete, not best-effort. */
@Service
@RequiredArgsConstructor
class WechatProvisioningCatalog {
    private final WechatAccountService accounts;
    private final JdbcTemplate jdbc;
    record Entry(String id, String title, String content, String primary, String deputy) {}
    record Existing(String id, boolean enabled, String fields, String source, String url) {}

    private static String eligible(String alias) {
        return alias+".enabled=1 AND ("+alias+".account_mode='OPEN_PLATFORM' OR ("+alias+".account_mode='DIRECT' AND COALESCE("+alias+".app_secret_encrypted,'')<>''))";
    }

    void checkAccount(String accountId) {
        if (accountId == null || accountId.isBlank()) throw new BusinessException(400, "请选择公众号");
        Map<String, Object> account = accounts.accountSummary(accountId);
        if (!Boolean.TRUE.equals(account.get("enabled"))) throw new BusinessException(409, "该公众号已停用");
        if (!"OPEN_PLATFORM".equals(account.get("mode")) && !("DIRECT".equals(account.get("mode")) && Boolean.TRUE.equals(account.get("secretConfigured"))))
            throw new BusinessException(409, "请配置本公众号的直连凭据或完成扫码授权");
    }

    @Transactional(rollbackFor = Exception.class)
    public List<Entry> refresh(String account) throws Exception {
        // Serialize snapshot replacement per account, not across tenants or for the entire setup job.
        if (jdbc.queryForList("SELECT a.id FROM wechat_mp_account a WHERE a.id=? AND "+eligible("a")+" FOR UPDATE",
                String.class, account).isEmpty()) throw new BusinessException(409, "公众号不可用");
        JSONObject reply = accounts.apiGet(account, "/cgi-bin/template/get_all_private_template");
        if (reply == null || (reply.containsKey("errcode") && !"0".equals(String.valueOf(reply.get("errcode"))))
                || !(reply.get("template_list") instanceof JSONArray list)) throw new BusinessException(502, "模板库同步失败");
        List<Entry> entries = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (Object raw : list) {
            if (!(raw instanceof JSONObject item) || !(item.get("template_id") instanceof String id)
                    || !id.matches("[A-Za-z0-9_-]{6,128}") || !ids.add(id)
                    || !(item.get("title") instanceof String title) || title.isBlank() || title.length() > 160
                    || !(item.get("content") instanceof String content)) throw new BusinessException(502, "模板库条目无效");
            entries.add(new Entry(id, title, content, item.getString("primary_industry"), item.getString("deputy_industry")));
        }
        jdbc.update("DELETE FROM wechat_mp_template_catalog WHERE account_id=?", account);
        for (Entry e : entries)
            jdbc.update("INSERT INTO wechat_mp_template_catalog(account_id,template_id,title,content,primary_industry,deputy_industry) VALUES(?,?,?,?,?,?)",
                    account, e.id(), e.title(), e.content(), e.primary(), e.deputy());
        jdbc.update("UPDATE wechat_mp_account SET last_checked_at=CURRENT_TIMESTAMP,last_error=NULL WHERE id=?", account);
        return entries;
    }

    Existing existing(String account, WechatProvisioningScheme scheme) {
        var matches = jdbc.query("SELECT template_id,enabled,fields_json,source,url FROM wechat_mp_template WHERE account_id=? AND role=? AND scenario=?",
                (rs, i) -> new Existing(rs.getString(1), rs.getBoolean(2), rs.getString(3),rs.getString(4),rs.getString(5)), account, scheme.role(), scheme.scenario());
        return matches.isEmpty() ? null : matches.get(0);
    }

    void suspendOwned(String account, WechatProvisioningScheme scheme) {
        jdbc.update("UPDATE wechat_mp_template SET enabled=0 WHERE account_id=? AND role=? AND scenario=? AND source='AUTO_SEMANTIC' AND enabled=1",account,scheme.role(),scheme.scenario());
    }
    @Transactional
    public boolean store(String account, WechatProvisioningScheme scheme, Entry verified, Map<String,String> fields, boolean replaceOwned, boolean verifiedReceipt, Set<String> recoveryIds) {
        // Recheck exact snapshot (Java string equality, not a case-insensitive SQL collation).
        var titles = scheme.titles();
        var current = jdbc.query("SELECT c.template_id,c.title,c.content,c.primary_industry,c.deputy_industry FROM wechat_mp_account a JOIN wechat_mp_template_catalog c ON c.account_id=a.id " +
                        "WHERE a.id=? AND "+eligible("a")+" FOR UPDATE",
                (rs, i) -> new Entry(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)), account);
        current = recoveryIds != null ? scheme.recoveryCandidates(current, recoveryIds, scheme.orderedKeywords()) : current.stream().filter(e -> verifiedReceipt ? verified.id().equals(e.id()) : titles.contains(WechatProvisioningScheme.normalize(e.title()))).toList();
        if (current.size() != 1 || !current.get(0).id().equals(verified.id())
                || !current.get(0).title().equals(verified.title()) || !Objects.equals(current.get(0).content(), verified.content())) return false;
        if (replaceOwned) return jdbc.update("UPDATE wechat_mp_template SET template_id=?,fields_json=?,url=?,enabled=1 WHERE account_id=? AND role=? AND scenario=? AND source='AUTO_SEMANTIC'",
                verified.id(),JSON.toJSONString(fields),scheme.url().isEmpty()?null:scheme.url(),account,scheme.role(),scheme.scenario())==1;
        // Never upsert: the unique key protects a manual save racing this insert.
        jdbc.update("INSERT INTO wechat_mp_template(account_id,role,scenario,template_id,fields_json,url,source,enabled) VALUES(?,?,?,?,?,?,?,1)",
                account, scheme.role(), scheme.scenario(), verified.id(), JSON.toJSONString(fields), scheme.url().isEmpty() ? null : scheme.url(),scheme.semantic()?"AUTO_SEMANTIC":"AUTHORITY");
        return true;
    }
}
