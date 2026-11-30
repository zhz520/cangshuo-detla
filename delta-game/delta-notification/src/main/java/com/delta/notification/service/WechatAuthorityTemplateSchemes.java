package com.delta.notification.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.delta.platform.PlatformService;
import lombok.RequiredArgsConstructor;
import java.util.*;
import static com.delta.notification.service.WechatAccountService.*;
import static com.delta.notification.service.WechatAccountTemplateStore.truncate;

/** Signed platform scheme snapshot; mutable account template IDs are never resolved here. */
@RequiredArgsConstructor
final class WechatAuthorityTemplateSchemes {
    private final PlatformService platform;
    /** Raw verified schemes for provisioning; presentation truncation/defaults must not drive writes. */
    JsonNode provisioningSchemes() {
        JsonNode project = platform.projectSnapshot();
        return project == null ? null : project.path("wechatTemplates").path("schemes");
    }

    List<Map<String, Object>> authoritySchemes() {
        List<Map<String, Object>> result = new ArrayList<>();
        try {
            JsonNode schemes = provisioningSchemes();
            if (schemes == null || !schemes.isArray()) return result;
            for (JsonNode scheme : schemes) {
                if (result.size() >= 40) break;
                String role = scheme.path("role").asText("").toUpperCase(Locale.ROOT);
                String scenario = scheme.path("scenario").asText("").toLowerCase(Locale.ROOT);
                if (!ROLES.contains(role) || !SCENARIOS.contains(scenario) || !appliesTo(role, scenario)) continue;
                Map<String, Object> fields = new LinkedHashMap<>();
                JsonNode fieldNode = scheme.path("fields");
                if (fieldNode.isObject()) {
                    var iterator = fieldNode.fields();
                    while (iterator.hasNext() && fields.size() < 20) {
                        var entry = iterator.next();
                        String source = entry.getValue().asText("");
                        if (entry.getKey().matches("[A-Za-z_]+[0-9]*") && source.matches("[A-Za-z][A-Za-z0-9_]{0,63}"))
                            fields.put(entry.getKey(), source);
                    }
                }
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("role", role);
                row.put("scenario", scenario);
                row.put("required", !new WechatProvisioningScheme(scheme).optionalReview());
                row.put("name", truncate(scheme.path("name").asText(""), 80));
                row.put("templateHint", truncate(scheme.path("templateHint").asText(""), 160));
                row.put("example", truncate(scheme.path("example").asText(""), 240));
                JsonNode suggestions = scheme.path("fieldSuggestions");
                if (suggestions.isArray() && suggestions.size() <= 20) row.put("fieldSuggestions", suggestions);
                row.put("priorityDisplaySource",scheme.path("priorityDisplaySource").asText(""));
                row.put("fields", fields);
                row.put("url", truncate(scheme.path("url").asText(""), 2000));
                if ("SEMANTIC".equals(scheme.path("mappingMode").asText())) {
                    row.put("mappingMode","SEMANTIC");
                    row.put("revision",scheme.path("id").asText()+":"+scheme.path("version").asInt());
                }
                row.put("version", scheme.path("version").asInt(1));
                result.add(row);
            }
        } catch (Exception ignored) {
            // A missing or stale authority snapshot must not hide the local account readiness.
        }
        return result;
    }

    Map<String, Object> authorityScheme(String role, String scenario) {
        return authoritySchemes().stream()
                .filter(row -> role.equals(row.get("role")) && scenario.equals(row.get("scenario")))
                .findFirst().orElse(null);
    }

}
