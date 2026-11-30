package com.delta.admin.config;

import java.nio.charset.StandardCharsets;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.sql.DriverManager;

/** Run from the candidate JAR in the database network namespace, without Spring or tenant jobs.
 * Database name is explicit; credentials are two lines on stdin, never arguments or logs. */
public final class MysqlSchemaPreflight {
    private MysqlSchemaPreflight() {}
    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !args[0].matches("[A-Za-z0-9_]+")) throw new IllegalArgumentException("database required");
        var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        String user = input.readLine(), password = input.readLine();
        if (user == null || user.isEmpty() || password == null || password.isEmpty()) throw new IllegalArgumentException("missing credentials");
        var validator = new MysqlSchemaValidator(MysqlSchemaPreflight.class.getResourceAsStream("/db/mysql-schema.tsv"));
        String url = "jdbc:mysql://127.0.0.1:3306/" + args[0] + "?connectTimeout=5000&socketTimeout=20000&allowPublicKeyRetrieval=true";
        try (var db = DriverManager.getConnection(url, user, password)) {
            if (!args[0].equals(db.getCatalog())) throw new IllegalStateException("unexpected catalog");
            db.setReadOnly(true);
            db.setAutoCommit(false);
            try (var statement = db.createStatement()) { statement.execute("START TRANSACTION READ ONLY"); }
            validator.validate(db, false);
            db.rollback();
            System.out.println("PASS: packaged inventory; exact=false; 0 mismatches");
        }
    }
}
