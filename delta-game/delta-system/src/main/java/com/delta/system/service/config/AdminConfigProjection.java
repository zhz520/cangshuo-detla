package com.delta.system.service.config;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.SysConfigService;
import java.util.*;

/** A missing editable field is virtual (no ID) until an explicit administrative save. */
public final class AdminConfigProjection {
    private AdminConfigProjection() {}
    public static List<SysConfig> read(SysConfigService configs, boolean paymentFallback) {
        var fields = BuiltinConfigCatalog.fields().stream().filter(BuiltinConfigCatalog.Field::editable).toList();
        var keys = new ArrayList<>(fields.stream().map(BuiltinConfigCatalog.Field::key).toList());
        keys.add("player.deposit_required");
        Map<String,SysConfig> rows = new HashMap<>();
        configs.list(new LambdaQueryWrapper<SysConfig>().in(SysConfig::getConfigKey, keys))
                .forEach(row -> rows.put(row.getConfigKey(), row));
        return fields.stream().map(f -> {
            var view = f.metadata();
            var stored = rows.get(f.key());
            String value = f.fallback();
            if (stored != null) {
                value = stored.getConfigValue();
                view.setId(stored.getId()); view.setCreatedAt(stored.getCreatedAt()); view.setUpdatedAt(stored.getUpdatedAt());
            } else if ("wx.pay.enabled".equals(f.key())) {
                value = String.valueOf(paymentFallback);
            } else if ("player.deposit_mode".equals(f.key())) {
                var old = rows.get("player.deposit_required");
                if (old != null && "false".equalsIgnoreCase(old.getConfigValue())) value = "NONE";
            }
            view.setConfigValue(f.secret() && value != null && !value.isBlank() ? ConfigValueRules.MASK : value);
            return view;
        }).toList();
    }
}
