package com.delta.admin.config;

import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatabaseCompatibilityTest {
    private static Connection connectionReporting(String product) throws SQLException {
        var db = mock(Connection.class);
        var metadata = mock(DatabaseMetaData.class);
        when(db.getMetaData()).thenReturn(metadata);
        when(metadata.getDatabaseProductName()).thenReturn(product);
        return db;
    }

    @Test void legacySignaturesAreDirectionalScopedAndNotAllowedForNewInstalls() {
        for (String key : List.of("guest_checkout_profile.created_at", "guest_checkout_profile.privacy_accepted_at",
                "guest_checkout_profile.updated_at", "guest_user_link.created_at", "player_deposit_refund.completed_at",
                "player_deposit_refund.created_at", "player_deposit_refund.reviewed_at", "player_deposit_refund.updated_at",
                "player_follow.created_at", "player_income_settlement.created_at", "player_income_settlement.updated_at",
                "user_favorite.created_at", "coupon_template.created_at", "invite_code.created_at", "invite_relation.created_at",
                "invite_reward.created_at", "invite_reward_debt.created_at", "analytics_daily_visitor.hits")) {
            var pair = key.split("\\.");
            boolean nullable = List.of("privacy_accepted_at", "completed_at", "reviewed_at").contains(pair[1]);
            String suffix = nullable ? "|yes|-" : "|no|-";
            boolean counted = pair[1].equals("hits"), invite = key.startsWith("invite_") || key.startsWith("coupon_");
            String want = counted ? "bigint unsigned|no|-" : invite ? "timestamp|no|-" : "datetime" + suffix;
            String got = counted ? "bigint|no|-" : invite ? "timestamp|yes|-" : "timestamp" + suffix;
            assertThat(MysqlSchemaValidator.legacyColumn(false, pair[0], pair[1], want, got)).isTrue();
            assertThat(MysqlSchemaValidator.legacyColumn(true, pair[0], pair[1], want, got)).isFalse();
            for (String invalid : new String[]{null, "bigint|yes|-", got.replace("|-", "|stored")}) {
                assertThat(MysqlSchemaValidator.legacyColumn(false, pair[0], pair[1], want, invalid)).isFalse();
            }
            assertThat(MysqlSchemaValidator.legacyColumn(false, pair[0], pair[1], got, want)).isFalse();
            assertThat(MysqlSchemaValidator.legacyColumn(false, "other", pair[1], want, got)).isFalse();
        }
        assertThat(MysqlSchemaValidator.legacyColumn(false, "player_income_settlement", "release_at",
                "datetime|no|-", "timestamp|no|-")).isFalse();
    }

    @Test void missingTableAndColumnReportTheExactRemediationWithoutAnyWrite() throws Exception {
        var db = connectionReporting("MySQL");
        when(db.getCatalog()).thenReturn("synthetic");
        when(db.prepareStatement(anyString())).thenAnswer(call -> {
            String query = call.getArgument(0);
            assertThat(query).startsWith("SELECT ").contains("table_schema=DATABASE()");
            var st = mock(PreparedStatement.class);
            when(st.executeQuery()).thenReturn(mock(ResultSet.class));
            return st;
        });
        String input = "T\texample\t-\tinnodb\tV001__example.sql\n"
                + "C\texample\tadded\tint|no|-\tV002__example.sql\n";
        var validator = new MysqlSchemaValidator(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> validator.validate(db, false)).isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("T:example.- -> V001__example.sql")
                    .hasMessageContaining("C:example.added -> V002__example.sql");
        }
        verify(db, never()).createStatement();
        verify(db, never()).commit();
    }

    @Test void missingObjectsPrioritizeEarliestMigrationOverAlphabeticalLaterColumns() throws Exception {
        var db = connectionReporting("MySQL");
        when(db.getCatalog()).thenReturn("synthetic");
        when(db.prepareStatement(anyString())).thenAnswer(call -> {
            var st = mock(PreparedStatement.class);
            when(st.executeQuery()).thenReturn(mock(ResultSet.class));
            return st;
        });
        var inventory = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            inventory.append("C\torder_batch\tcol_").append(String.format("%02d", i))
                    .append("\tint|no|-\tdeploy/migration/mysql/V019__product_addons_and_order_batches.sql\n");
        }
        inventory.append("C\tuser\tbio\tvarchar(160)|yes|-\tdeploy/migration/mysql/V013__public_user_home.sql\n");
        inventory.append("C\tuser\tmanual_membership_level_id\tbigint|yes|-\tdeploy/migration/mysql/V014__category_radius_manual_membership.sql\n");
        var validator = new MysqlSchemaValidator(new ByteArrayInputStream(inventory.toString().getBytes(StandardCharsets.UTF_8)));
        assertThatThrownBy(() -> validator.validate(db, false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Database schema mismatch (22):")
                .hasMessageContaining("C:user.bio -> deploy/migration/mysql/V013__public_user_home.sql")
                .hasMessageContaining("C:user.manual_membership_level_id -> deploy/migration/mysql/V014__category_radius_manual_membership.sql");
    }

    @Test void cannotInspectWithoutACurrentCatalogOrRouteToADefaultDatabaseInSharedMode() throws Exception {
        var validator = new MysqlSchemaValidator(getClass().getResourceAsStream("/db/mysql-schema.tsv"));
        var db = connectionReporting("MySQL");
        assertThatThrownBy(() -> validator.validate(db, true)).hasMessageContaining("selected database");
        verify(db, never()).prepareStatement(anyString());
        var props = new TenantProperties();
        props.setEnabled(true);
        var tenant = new TenantProperties.Tenant();
        tenant.setHosts(List.of("sample.invalid"));
        props.getTenants().put("sample", tenant);
        var data = mock(DataSource.class);
        var startup = new DatabaseCompatibility(data, new TenantRegistry(props));
        assertThatThrownBy(startup::ensure).hasMessageContaining("tenant-routed");
        verifyNoInteractions(data);
    }

    @Test void mysqlModeH2CannotStartTheProductionBean() {
        var h2 = new JdbcDataSource();
        h2.setURL("jdbc:h2:mem:;MODE=MySQL");
        new ApplicationContextRunner()
                .withBean(DataSource.class, () -> h2)
                .withBean(TenantRegistry.class, () -> new TenantRegistry(new TenantProperties()))
                .withUserConfiguration(DatabaseCompatibility.class)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(SQLFeatureNotSupportedException.class)
                            .hasRootCauseMessage("Schema validation requires MySQL; JDBC database product: H2");
                });
    }

    @Test void unsupportedOrUnidentifiedDialectCannotReachCatalogQueries() throws Exception {
        var validator = new MysqlSchemaValidator(getClass().getResourceAsStream("/db/mysql-schema.tsv"));
        for (String product : new String[] {"MariaDB", "PostgreSQL", "", null}) {
            var db = connectionReporting(product);
            assertThatThrownBy(() -> validator.validate(db, true)).isInstanceOf(SQLFeatureNotSupportedException.class)
                    .hasMessageEndingWith(product == null || product.isEmpty() ? "unknown" : product);
            verify(db).getMetaData();
            verifyNoMoreInteractions(db);
        }
    }

    @Test void metadataReadFailureIsNotTreatedAsSuccessfulValidation() throws Exception {
        var validator = new MysqlSchemaValidator(getClass().getResourceAsStream("/db/mysql-schema.tsv"));
        var db = mock(Connection.class);
        var failure = new SQLException("synthetic metadata unavailable");
        when(db.getMetaData()).thenThrow(failure);
        assertThatThrownBy(() -> validator.validate(db, false)).isSameAs(failure);
        verify(db).getMetaData();
        verifyNoMoreInteractions(db);
    }

    @Test void missingEmptyOrDuplicatePackagedContractsCannotStart() {
        assertThatThrownBy(() -> new MysqlSchemaValidator(null)).hasMessageContaining("mysql-schema.tsv");
        assertThatThrownBy(() -> new MysqlSchemaValidator(new ByteArrayInputStream(new byte[0]))).hasMessageContaining("Empty");
        byte[] twice = "T\tt\t-\tinnodb\tv1.sql\nT\tt\t-\tinnodb\tv1.sql\n".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> new MysqlSchemaValidator(new ByteArrayInputStream(twice))).hasMessageContaining("Invalid");
    }
}
