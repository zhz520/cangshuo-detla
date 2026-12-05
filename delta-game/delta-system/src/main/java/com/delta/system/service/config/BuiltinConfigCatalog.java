package com.delta.system.service.config;

import com.delta.system.entity.SysConfig;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;

/** Explicit allowlist, shared with the data-only installer and migration audit.
 * Absence is not permission to initialize the database during GET. */
public final class BuiltinConfigCatalog {
    private BuiltinConfigCatalog() {}
    public record Field(String key, String name, String type, String group, String remark,
                        String owner, @JsonProperty("default") String fallback, boolean seed) {
        boolean editable() { return Set.of("system","secret","notice","callback").contains(owner); }
        boolean secret() { return "secret".equals(owner); }
        SysConfig metadata() {
            var row = new SysConfig();
            row.setConfigKey(key); row.setConfigName(name); row.setConfigGroup(group);
            row.setValueType(type); row.setRemark(remark);
            return row;
        }
    }
    private static final Map<String,Field> FIELDS = load();
    private static Map<String,Field> load() {
        var result = new LinkedHashMap<String,Field>();
        try (var input = BuiltinConfigCatalog.class.getResourceAsStream("/config/sys-config-standard.json")) {
            for (var f : new ObjectMapper().readValue(input, Field[].class))
                if (result.put(f.key(), f) != null) throw new IllegalArgumentException("duplicate config key");
        } catch (Exception e) { throw new ExceptionInInitializerError(e); }
        return Collections.unmodifiableMap(result);
    }
    public static Field field(String key) { return FIELDS.get(key); }
    static Collection<Field> fields() { return FIELDS.values(); }
}
