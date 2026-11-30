package com.delta.notification.service;

import com.alibaba.fastjson2.JSON;
import com.delta.common.tenant.TenantKeyEncoder;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Evidence for a library selection belongs to one tenant + account, never to the title alone. */
record WechatSelectionEvidence(String account, JsonNode schemes, StringRedisTemplate redis, TenantKeyEncoder tenantKeys) {
    // Positive receipts only, narrowed to this tenant/account and the exact signed library short ID.
    // Include unmodified sibling scopes even when this job retries just one changed role.
    Set<String> relatedIds(WechatProvisioningScheme target) {
        var ids = new HashSet<String>();
        for (var node : schemes) {
            var sibling = new WechatProvisioningScheme(node);
            if (!sibling.semantic() || !target.shortId().equals(sibling.shortId()) ||
                    !WechatAccountService.appliesTo(sibling.role(), sibling.scenario())) continue;
            var keys = sibling.orderedKeywords();
            if (keys == null || sibling.addBody(keys) == null) continue;
            var id = redis.opsForValue().get(receiptKey(sibling.shortId(),keys));
            if (id != null && !WechatTemplateProvisioner.PENDING.equals(id)) ids.add(id);
        }
        return ids;
    }

    static Set<String> fingerprints(List<WechatProvisioningCatalog.Entry> entries) {
        var result=new HashSet<String>();
        for(var e:entries) result.add(UUID.nameUUIDFromBytes(JSON.toJSONBytes(Arrays.asList(e.id(),e.title(),e.content(),e.primary(),e.deputy()))).toString());
        return result;
    }
    String receiptKey(String shortId, List<String> orderedKeywords) {
        // Hash exactly the keyword array sent to WeChat; swapping two positions selects another variant.
        var hash = UUID.nameUUIDFromBytes(JSON.toJSONString(orderedKeywords).getBytes(StandardCharsets.UTF_8));
        return tenantKeys.key("wechat:template-add:" + account + ":" + shortId + ":" + hash);
    }
}
