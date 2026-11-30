package com.delta.platform;

import com.delta.common.tenant.TenantDefinition;
import com.delta.system.service.config.InstanceWebUrls;

import java.util.ArrayList;
import java.util.function.Function;

/** Resolve one instance's signed registration and narrow it to the routed tenant. */
final class RegisteredWebDomains {
    private RegisteredWebDomains() {}

    static InstanceWebUrls resolve(PlatformStateStore.State state, TenantDefinition tenant, String customerId,
                                   PlatformProperties properties, Function<PlatformStateStore.State, PlatformLicense.Claims> verify) {
        var project = state.remoteProject(); // Verified by PlatformRemote before persistence.
        InstanceWebUrls authorized;
        if (project != null) {
            if (!state.instanceId().equals(project.path("instanceId").asText())
                    || !customerId.equals(project.path("customerId").asText())) return InstanceWebUrls.NONE;
            var rules = new ArrayList<String>();
            var domains = project.path("allowedDomains");
            if (domains.isArray()) domains.forEach(d -> { if (d.isTextual()) rules.add(d.textValue()); });
            authorized = new InstanceWebUrls(rules);
        } else if (state.license() != null) {
            var signed = verify.apply(state);
            authorized = signed == null || signed.allowedDomains() == null ? InstanceWebUrls.NONE
                    : new InstanceWebUrls(signed.allowedDomains());
        } else if (properties.getReportUrl() != null && !properties.getReportUrl().isBlank()) {
            return InstanceWebUrls.NONE; // First sync pending: no project registration yet.
        } else {
            return new InstanceWebUrls(tenant == null ? properties.getRegisteredDomains() : tenant.hosts());
        }
        return tenant == null ? authorized
                : new InstanceWebUrls(tenant.hosts().stream().filter(authorized::permits).toList());
    }
}
