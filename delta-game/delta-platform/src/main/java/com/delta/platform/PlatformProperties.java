package com.delta.platform;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Data
@Component
@ConfigurationProperties(prefix = "platform")
public class PlatformProperties {
    private String customerId = "unconfigured";
    private String statePath = "./.local/platform/state.json";
    private String publicKeyPath = "";
    /** Explicit deployment registration for standalone installations without an authority or license. */
    private java.util.List<String> registeredDomains = java.util.List.of();
    private String reportUrl = "";
}
