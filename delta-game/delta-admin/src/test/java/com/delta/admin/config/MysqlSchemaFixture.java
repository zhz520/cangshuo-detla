package com.delta.admin.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;

/** Used only by the owned, loopback-only MySQL 8.4 fixture; no application or external service boot. */
public final class MysqlSchemaFixture {
    public static void main(String[] args) throws Exception {
        String name = args[1];
        if (!name.matches("delta_p2a_[0-9a-f]{32}(_legacy)?")) throw new IllegalArgumentException("fixture name");
        int port = Integer.parseInt(args[0]);
        if (port <= 0 || port > 65535) throw new IllegalArgumentException("fixture port");
        String url = "jdbc:mysql://127.0.0.1:" + port + "/" + name
                + "?sslMode=DISABLED&allowPublicKeyRetrieval=true&connectTimeout=5000&socketTimeout=15000";
        var validator = new MysqlSchemaValidator(Files.newInputStream(Path.of(args[2])));
        try (var db = DriverManager.getConnection(url, "schema_reader", System.getenv("P2A_FIXTURE_AUTH"))) {
            validator.validate(db, !args[3].equals("compatible"));
        }
    }
}
