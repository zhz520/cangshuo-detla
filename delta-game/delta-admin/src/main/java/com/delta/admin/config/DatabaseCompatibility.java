package com.delta.admin.config;

import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.TenantRoutingDataSource;
import com.delta.common.tenant.TenantStartup;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.io.IOException;

/** Fail startup before serving traffic; never migrate or seed a tenant here. */
@Component
public class DatabaseCompatibility {
    private final DataSource source;
    private final TenantRegistry tenants;
    private final MysqlSchemaValidator validator;

    public DatabaseCompatibility(DataSource source, TenantRegistry tenants) throws IOException {
        this.source = source;
        this.tenants = tenants;
        this.validator = new MysqlSchemaValidator(getClass().getResourceAsStream("/db/mysql-schema.tsv"));
    }

    @PostConstruct
    public void ensure() {
        if (tenants.isSharedEnabled() && !(source instanceof TenantRoutingDataSource)) {
            throw new IllegalStateException("Shared schema validation requires tenant-routed databases");
        }
        TenantStartup.forEachActive(tenants, () -> {
            try (var db = source.getConnection()) {
                validator.validate(db, false);
            }
        });
    }
}
