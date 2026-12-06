package com.delta.admin.config;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** SELECT-only: the same verifier is called by startup and the isolated MySQL gate. */
public final class MysqlSchemaValidator {
    private record Key(String kind, String table, String member) {}
    private record Requirement(String signature, String artifact) {}
    private final Map<Key, Requirement> expected = new LinkedHashMap<>();

    public MysqlSchemaValidator(InputStream inventory) throws IOException {
        if (inventory == null) throw new IOException("Missing packaged inventory: db/mysql-schema.tsv");
        try (var in = new BufferedReader(new InputStreamReader(inventory, StandardCharsets.UTF_8))) {
            for (String line; (line = in.readLine()) != null;) {
                String[] fields = line.split("\t", -1);
                if (fields.length != 5 || !List.of("T", "C", "I", "F", "R", "H", "J", "K").contains(fields[0])
                        || expected.put(new Key(fields[0], fields[1], fields[2]),
                        new Requirement(fields[3], fields[4])) != null) throw new IOException("Invalid packaged inventory");
            }
        }
        if (expected.isEmpty()) throw new IOException("Empty packaged inventory");
    }

    public void validate(Connection db, boolean exact) throws SQLException {
        // Check the routed connection, not a profile, JDBC URL, or configured driver.
        var metadata = db.getMetaData();
        String product = metadata == null ? null : metadata.getDatabaseProductName();
        if (!"MySQL".equalsIgnoreCase(product)) {
            throw new SQLFeatureNotSupportedException("Schema validation requires MySQL; JDBC database product: "
                    + (product == null || product.isBlank() ? "unknown" : product), "0A000");
        }
        String catalog = db.getCatalog();
        if (catalog == null || catalog.isBlank()) throw new SQLException("Schema validation needs a selected database");
        Map<Key, String> actual = new HashMap<>();
        query(db, "SELECT table_name,engine,table_collation,table_comment FROM information_schema.tables WHERE table_schema=DATABASE() AND table_type='BASE TABLE'",
                r -> {
                    String table = r.getString(1);
                    actual.put(new Key("T", table, "-"), lower(r.getString(2)) + "|" + lower(r.getString(3)));
                    Key comment = new Key("H", table, "-");
                    if (expected.containsKey(comment)) actual.put(comment, r.getString(4));
                });
        query(db, "SELECT table_name,column_name,column_type,is_nullable,extra,collation_name,column_comment FROM information_schema.columns WHERE table_schema=DATABASE()",
                r -> {
                    String type = lower(r.getString(3)), extra = lower(r.getString(5));
                    String flags = extra.contains("auto_increment") ? "auto" : extra.contains("stored generated") ? "stored"
                            : extra.contains("virtual generated") ? "virtual" : "-";
                    actual.put(new Key("C", r.getString(1), r.getString(2)), (type.equals("tinyint(1)") ? "tinyint" : type)
                            + "|" + lower(r.getString(4)) + "|" + flags);
                    Key collation = new Key("K", r.getString(1), r.getString(2));
                    if (expected.containsKey(collation)) actual.put(collation, lower(r.getString(6)));
                    Key comment = new Key("J", r.getString(1), r.getString(2));
                    if (expected.containsKey(comment)) actual.put(comment, r.getString(7));
                });
        query(db, "SELECT table_name,index_name,non_unique,column_name,sub_part,collation,is_visible FROM information_schema.statistics "
                        + "WHERE table_schema=DATABASE() ORDER BY table_name,index_name,seq_in_index",
                r -> {
                    Key key = new Key("I", r.getString(1), r.getString(2));
                    String part = r.getString(4);
                    if (r.getObject(5) != null || "D".equals(r.getString(6)) || !"YES".equals(r.getString(7))) part += "~";
                    String prefix = r.getBoolean(3) ? "key|" : "unique|";
                    actual.put(key, actual.containsKey(key) ? actual.get(key) + "," + part : prefix + part);
                });
        if (List.of("id", "checksum", "source").stream().allMatch(c -> actual.containsKey(new Key("C", "schema_migrations", c)))) {
            query(db, "SELECT id,checksum FROM schema_migrations WHERE source='CANONICAL' AND id LIKE 'mysql/%'",
                    r -> actual.put(new Key("R", "schema_migrations", r.getString(1)), r.getString(2)));
        }
        List<Map.Entry<String, String>> missing = new ArrayList<>();
        expected.forEach((key, req) -> {
            String value = actual.get(key);
            boolean ok = key.kind.equals("F") ? !actual.containsKey(new Key("I", key.table, key.member)) : req.signature.equals(value);
            // Published DDL sometimes inherited the database collation. Do not convert an existing tenant's tables.
            if (!exact && key.kind.equals("T") && value != null) ok = value.startsWith("innodb|");
            // Some released CREATE TABLEs gave an equivalent index a different name. Never accept a different
            // uniqueness, column order, prefix length or visibility. Fresh installs must match the names as well.
            if (!ok && !exact && key.kind.equals("I") && value == null && !key.member.equals("PRIMARY")) {
                ok = actual.entrySet().stream().anyMatch(e -> e.getKey().kind.equals("I") && e.getKey().table.equals(key.table)
                        && !e.getKey().member.equals("PRIMARY") && req.signature.equals(e.getValue()));
            }
            if (!ok && key.kind.equals("C")) ok = legacyColumn(exact, key.table, key.member, req.signature, value);
            if (!ok) missing.add(Map.entry(req.artifact, key.kind + ":" + key.table + "." + key.member + " -> " + req.artifact));
        });
        if (exact && !expected.keySet().containsAll(actual.keySet())) {
            missing.add(Map.entry("~", "unexpected schema objects (exact empty-install check)"));
        }
        if (!missing.isEmpty()) {
            // Report the earliest missing migration artifacts first so later multi-column deltas cannot crowd them out.
            missing.sort(Map.Entry.comparingByKey());
            var summary = missing.stream().limit(16).map(Map.Entry::getValue).toList();
            throw new IllegalStateException("Database schema mismatch (" + missing.size() + "): "
                    + String.join("; ", summary)
                    + ". Back up and review deploy/migration/mysql/history.json before applying the canonical plan; startup made no changes.");
        }
    }

    // Directional exceptions for observed 1.19 columns only. Never relax a missing column,
    // its generated flags, unrelated nullability, or the empty-install contract.
    static boolean legacyColumn(boolean exact, String table, String column, String want, String got) {
        if (exact || got == null) return false;
        return switch (table + "." + column) {
            case "guest_checkout_profile.created_at", "guest_checkout_profile.privacy_accepted_at",
                 "guest_checkout_profile.updated_at", "guest_user_link.created_at",
                 "player_deposit_refund.completed_at", "player_deposit_refund.created_at",
                 "player_deposit_refund.reviewed_at", "player_deposit_refund.updated_at",
                 "player_follow.created_at", "player_income_settlement.created_at",
                 "player_income_settlement.updated_at", "user_favorite.created_at" ->
                    ("datetime|no|-".equals(want) && "timestamp|no|-".equals(got))
                    || ("datetime|yes|-".equals(want) && "timestamp|yes|-".equals(got));
            case "coupon_template.created_at", "invite_code.created_at", "invite_relation.created_at",
                 "invite_reward.created_at", "invite_reward_debt.created_at" ->
                    "timestamp|no|-".equals(want) && "timestamp|yes|-".equals(got);
            case "analytics_daily_visitor.hits" ->
                    "bigint unsigned|no|-".equals(want) && "bigint|no|-".equals(got);
            default -> false;
        };
    }

    private static String lower(String value) { return value == null ? "" : value.toLowerCase(Locale.ROOT); }
    @FunctionalInterface private interface Row { void accept(ResultSet result) throws SQLException; }
    private static void query(Connection db, String sql, Row row) throws SQLException {
        try (var statement = db.prepareStatement(sql)) {
            statement.setQueryTimeout(15);
            try (var results = statement.executeQuery()) {
                while (results.next()) row.accept(results);
            }
        }
    }
}
