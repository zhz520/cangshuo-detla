package com.delta.admin;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/** Explicit CI run (not a second H2 unit suite). Inherits the same five business assertions. */
class ProductSkuMySqlIT extends ProductSkuIntegrationTest {
    @Autowired private JdbcTemplate nativeDb;

    @BeforeAll static void requireNativeEngine(){
        assertThat(System.getenv("DELTA_SKU_MYSQL")).as("launch via check_sku_mysql.py").isEqualTo("1");
    }

    @Test void canonicalStockAndOrderUseInnoDb(){
        assertThat(nativeDb.queryForObject("SELECT VERSION()",String.class)).startsWith("8.4.");
        assertThat(nativeDb.queryForList("""
                SELECT table_name FROM information_schema.tables
                WHERE table_schema=DATABASE() AND engine='InnoDB'
                AND table_name IN ('order','product','product_sku','order_sku_hold')
                """,String.class)).containsExactlyInAnyOrder("order","product","product_sku","order_sku_hold");
    }

    // A stale Surefire report alone can never attest to execution on this newly created database.
    @AfterEach void recordNativeCase(TestInfo test){
        nativeDb.update("INSERT INTO sku_qa_case(method) VALUES(?)",test.getTestMethod().orElseThrow().getName());
    }
}
