package com.delta.system.service.config;

import com.delta.common.exception.BusinessException;
import com.delta.common.notification.NotificationTemplateSources;

/** JSON field mappings and destinations for the existing official-account and SMS template formats. */
final class NotificationTemplateRules {
    private NotificationTemplateRules() {}

    static void official(String value) {
        try {
            var obj = com.alibaba.fastjson2.JSON.parseObject(value);
            validateOfficialTemplateNode(obj);
        } catch (Exception e) {
            throw new BusinessException(400,"模板映射须包含templateId和有效fields字段映射");
        }
    }

    private static void validateOfficialTemplateNode(com.alibaba.fastjson2.JSONObject obj) {
        if (obj == null) throw new IllegalArgumentException();
        if (obj.isEmpty()) return;
        if (obj.getString("templateId") == null || obj.getString("templateId").isBlank()) throw new IllegalArgumentException();
        var fields = obj.getJSONObject("fields");
        if (fields == null || fields.isEmpty() || fields.size() > 20) throw new IllegalArgumentException();
        for (String field : fields.keySet()) {
            if (!field.matches("[A-Za-z_]+[0-9]*")
                    || !NotificationTemplateSources.KEYS.contains(fields.getString(field))) {
                throw new IllegalArgumentException();
            }
        }
        String url = obj.getString("url");
        if (url != null && !url.isBlank()) {
            if (url.length() > 2000) throw new IllegalArgumentException();
            var uri = java.net.URI.create(url.trim());
            String scheme = java.util.Objects.toString(uri.getScheme(),"").toLowerCase(java.util.Locale.ROOT);
            if (!java.util.Set.of("http","https").contains(scheme) || uri.getHost() == null || uri.getUserInfo() != null || uri.getFragment() != null) throw new IllegalArgumentException();
        }
        var mini = obj.getJSONObject("miniprogram");
        if (mini != null) {
            String appid = java.util.Objects.toString(mini.getString("appid"),"").trim();
            String pagepath = java.util.Objects.toString(mini.getString("pagepath"),"").trim();
            if (!appid.isBlank() || !pagepath.isBlank()) {
                if (!appid.matches("[A-Za-z0-9_-]{2,64}") || pagepath.isBlank() || pagepath.length() > 200) throw new IllegalArgumentException();
            }
        }
    }

    static void officialRoles(String value) {
        try {
            var templates = com.alibaba.fastjson2.JSON.parseObject(value);
            if (templates == null) throw new IllegalArgumentException();
            java.util.Set<String> groups = java.util.Set.of("new_order","order_status","order_accepted","order_completed","material_reviewed","withdraw_reviewed","refund_status","complaint_status","staff_review");
            for (String group : templates.keySet()) {
                if (!groups.contains(group)) throw new IllegalArgumentException();
                Object node = templates.get(group);
                if (!(node instanceof com.alibaba.fastjson2.JSONObject template)) throw new IllegalArgumentException();
                validateOfficialTemplateNode(template);
            }
        } catch (Exception e) {
            throw new BusinessException(400,"角色模板组须按事件分组配置templateId和有效fields字段映射");
        }
    }

    static void smsRoles(String value) {
        try {
            var templates = com.alibaba.fastjson2.JSON.parseObject(value);
            if (templates == null) throw new IllegalArgumentException();
            java.util.Set<String> groups = java.util.Set.of("new_order","order_status","refund_status","complaint_status","staff_review");
            java.util.Set<String> sources = NotificationTemplateSources.KEYS;
            for (String group : templates.keySet()) {
                if (!groups.contains(group)) throw new IllegalArgumentException();
                Object node = templates.get(group);
                if (!(node instanceof com.alibaba.fastjson2.JSONObject template)) throw new IllegalArgumentException();
                if (template.isEmpty()) continue;
                if (template.getString("templateCode") == null || template.getString("templateCode").isBlank()) throw new IllegalArgumentException();
                var fields = template.getJSONObject("fields");
                if (fields == null || fields.isEmpty()) throw new IllegalArgumentException();
                for (String field : fields.keySet()) {
                    if (!field.matches("[A-Za-z_]+[0-9]*") || !sources.contains(fields.getString(field))) throw new IllegalArgumentException();
                }
            }
        } catch (Exception e) {
            throw new BusinessException(400,"短信角色模板组须按事件分组配置templateCode和有效fields字段映射");
        }
    }
}
