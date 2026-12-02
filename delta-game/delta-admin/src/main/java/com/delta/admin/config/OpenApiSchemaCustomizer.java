package com.delta.admin.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Schema;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Keeps write-only credentials out of the published OpenAPI document.
 * Runtime serialization is already protected by Jackson; this closes the
 * contract/schema exposure as well.
 */
@Configuration
public class OpenApiSchemaCustomizer {

    @Bean
    public OpenApiCustomizer hideWriteOnlyCredentials() {
        return openApi -> {
            markWriteOnly(openApi, "Admin", "password");
            markWriteOnly(openApi, "SettingsRequest", "accessKeySecret");
        };
    }

    /** Published SDK names: both legacy Java handlers are named cancel; discovery order is not a contract. */
    @Bean
    public OpenApiCustomizer publishedCancellationIds() {
        return api -> {
            if (api.getPaths() == null) return;
            java.util.Map.of("/player/deposit/refund/{id}/cancel", "cancel",
                    "/order/{id}/cancel", "cancel_1").forEach((path, id) -> {
                var entry = api.getPaths().get(path);
                if (entry != null && entry.getPost() != null) entry.getPost().setOperationId(id);
            });
        };
    }

    /** Only the two settings writes reject an unregistered tenant URL at the HTTP layer. */
    @Bean
    public OpenApiCustomizer tenantUrlWriteResponses() {
        return api -> {
            for (String path : java.util.List.of("/system/config", "/system/config/batch")) {
                var entry = api.getPaths() == null ? null : api.getPaths().get(path);
                if (entry == null || entry.getPut() == null) continue;
                var write = entry.getPut();
                var content = write.getResponses().get("200").getContent();
                write.getResponses().addApiResponse("400", new io.swagger.v3.oas.models.responses.ApiResponse()
                        .description("站点或回调地址无效；消息列出当前实例允许的域名").content(content));
            }
        };
    }

    private void markWriteOnly(OpenAPI openApi, String schemaName, String property) {
        Schema<?> schema = schema(openApi, schemaName);
        if (schema != null && schema.getProperties() != null) {
            Schema<?> value = (Schema<?>) schema.getProperties().get(property);
            if (value != null) {
                value.setWriteOnly(true);
                value.setFormat("password");
            }
        }
    }

    private Schema<?> schema(OpenAPI openApi, String schemaName) {
        if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) return null;
        return openApi.getComponents().getSchemas().get(schemaName);
    }

    private void hideProperty(OpenAPI openApi, String schemaName, String property) {
        Schema<?> schema = schema(openApi, schemaName);
        if (schema != null && schema.getProperties() != null) {
            schema.getProperties().remove(property);
        }
    }
}


