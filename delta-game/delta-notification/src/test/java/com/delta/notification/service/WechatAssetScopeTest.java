package com.delta.notification.service;

import com.alibaba.fastjson2.JSONObject;
import com.delta.common.exception.BusinessException;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WechatAssetScopeTest {
    private final WechatAccountService accounts = mock(WechatAccountService.class);
    private JdbcTemplate jdbc;
    private WechatOperationsService operations;

    @BeforeEach
    void setUp() {
        var source = new JdbcDataSource();
        source.setURL("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc = new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE wechat_material(account_id VARCHAR,media_id VARCHAR,material_type VARCHAR," +
                "name VARCHAR,url VARCHAR,update_time TIMESTAMP,PRIMARY KEY(account_id,media_id))");
        jdbc.execute("CREATE TABLE wechat_tag(account_id VARCHAR,tag_id BIGINT,name VARCHAR,fan_count INT," +
                "synced_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,PRIMARY KEY(account_id,tag_id))");
        operations = new WechatOperationsService(jdbc, accounts, mock(WechatOpenPlatformClient.class));
    }

    @Test
    void materialUploadAndListingDoNotOverwriteAnotherAccountsSameMediaId() throws Exception {
        jdbc.update("INSERT INTO wechat_material VALUES('other','m','image','original',NULL,CURRENT_TIMESTAMP)");
        byte[] bytes = {1,2,3};
        when(accounts.uploadMaterial("mine","image","local.png","image/png",bytes))
                .thenReturn(new JSONObject(Map.of("media_id","m")));
        assertThat(operations.uploadMaterial("mine"," IMAGE ","local.png","image/png",bytes))
                .containsEntry("name","local.png").containsEntry("mediaId","m");
        assertThat(operations.materials("other","image")).singleElement().satisfies(row ->
                assertThat(row).containsEntry("name","original"));
        assertThat(operations.materials("mine","video")).isEmpty();
    }

    @Test
    void tagRefreshValidatesProviderResultBeforeReplacingOnlyThatAccountsRows() throws Exception {
        jdbc.update("INSERT INTO wechat_tag(account_id,tag_id,name,fan_count) VALUES('mine',2,'old',1),('other',2,'keep',2)");
        when(accounts.apiGet("mine","/cgi-bin/tags/get")).thenReturn(
                new JSONObject(Map.of("errcode",45009)),
                new JSONObject(Map.of("tags", List.of(Map.of("id",3,"name","fresh","count",7)))));
        assertThatThrownBy(() -> operations.syncTags("mine")).isInstanceOf(BusinessException.class).hasMessageContaining("45009");
        assertThat(operations.tags("mine")).singleElement().satisfies(row -> assertThat(row).containsEntry("name","old"));
        assertThat(operations.syncTags("mine")).singleElement().satisfies(row ->
                assertThat(row).containsEntry("name","fresh").containsEntry("fanCount",7));
        assertThat(operations.tags("other")).singleElement().satisfies(row -> assertThat(row).containsEntry("name","keep"));
    }
}
