package com.delta.common.file.service;

import com.delta.common.tenant.TenantContext;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Arrays;
import java.util.List;

public final class PublicImageEvents {
    private PublicImageEvents() {}

    public record Uploaded(String tenantId, String path, String name, long bytes, BoundedImageEncoding.Info info) {}
    public record Detached(String tenantId, List<String> before, List<String> after) {}

    public static List<String> fields(String... values) {
        return Arrays.stream(values).filter(value -> value != null && !value.isBlank()).toList();
    }

    public static void detached(ApplicationEventPublisher events, List<String> before, List<String> after) {
        if (events == null || before.equals(after) || before.stream().noneMatch(value -> value.contains("/file/"))) return;
        events.publishEvent(new Detached(TenantContext.currentIdOrNull(), List.copyOf(before), List.copyOf(after)));
    }
}
