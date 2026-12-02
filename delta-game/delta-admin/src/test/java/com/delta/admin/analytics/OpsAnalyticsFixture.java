package com.delta.admin.analytics;

import java.util.Objects;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Integration tests never take a JDBC URL, remote host or privileged application credential. */
public final class OpsAnalyticsFixture {
    private OpsAnalyticsFixture() {}

    public static DataSource dataSource() {
        String name = Objects.requireNonNull(System.getenv("OPS_QA_SCHEMA"), "use the owned MySQL test runner");
        String port = Objects.requireNonNull(System.getenv("OPS_QA_PORT"));
        String password = Objects.requireNonNull(System.getenv("OPS_QA_AUTH"));
        if (!name.matches("delta_p2a_[0-9a-f]{32}") || !port.matches("[1-9][0-9]{0,4}")
                || Integer.parseInt(port) > 65535 || !password.matches("[0-9a-f]{48}")) {
            throw new IllegalArgumentException("invalid isolated fixture identity");
        }
        String url = "jdbc:mysql://127.0.0.1:" + port + "/" + name
                + "?sslMode=DISABLED&allowPublicKeyRetrieval=true&connectTimeout=5000&socketTimeout=15000"
                + "&connectionTimeZone=Asia%2FShanghai&forceConnectionTimeZoneToSession=true";
        return new DriverManagerDataSource(url, "ops_fixture", password);
    }
}
