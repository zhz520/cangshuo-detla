package com.delta.admin;

import com.delta.common.exception.BusinessException;
import com.delta.system.service.SysConfigService;
import com.delta.user.service.InviteService;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InviteServiceTest {
    JdbcTemplate jdbc;
    SysConfigService configs;
    InviteService service;

    @BeforeEach
    void setup() {
        JdbcDataSource ds = new JdbcDataSource();
        ds.setURL("jdbc:h2:mem:invite-svc-" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER");
        jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE `user`(id BIGINT PRIMARY KEY,status INT DEFAULT 1,deleted INT DEFAULT 0)");
        jdbc.execute("CREATE TABLE invite_code(user_id BIGINT PRIMARY KEY,code VARCHAR(16) UNIQUE)");
        jdbc.execute("CREATE TABLE invite_relation(id BIGINT AUTO_INCREMENT PRIMARY KEY,inviter_id BIGINT,invitee_id BIGINT UNIQUE,code VARCHAR(16),status VARCHAR(16),created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("CREATE TABLE invite_reward(id BIGINT AUTO_INCREMENT PRIMARY KEY,inviter_id BIGINT,amount DECIMAL(12,2))");
        jdbc.execute("CREATE TABLE `order`(id BIGINT PRIMARY KEY,user_id BIGINT,status VARCHAR(32))");
        jdbc.update("INSERT INTO `user`(id,status,deleted) VALUES(1,1,0),(2,1,0),(3,0,1)");
        jdbc.update("INSERT INTO invite_code(user_id,code) VALUES(1,'AB23CD45'),(3,'ZZ99YY88')");
        configs = mock(SysConfigService.class);
        service = new InviteService(jdbc, configs);
    }

    @Test
    void disabledInviteSwitchPreventsBindingAndReportsStateInInfo() {
        when(configs.getConfigValue("marketing.invite.enabled", "false")).thenReturn("false");
        assertThat(service.info(1L)).containsEntry("enabled", false);
        assertThatThrownBy(() -> service.bind(2L, "AB23CD45"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(403));

        when(configs.getConfigValue("marketing.invite.enabled", "false")).thenReturn("true");
        assertThat(service.info(1L)).containsEntry("enabled", true);
        service.bind(2L, "AB23CD45");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invite_relation WHERE inviter_id=1 AND invitee_id=2", Integer.class))
                .isEqualTo(1);
    }

    @Test
    void archivedInviterCodeCannotBeBound() {
        when(configs.getConfigValue("marketing.invite.enabled", "false")).thenReturn("true");
        assertThatThrownBy(() -> service.bind(2L, "ZZ99YY88"))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(404));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM invite_relation", Integer.class)).isZero();
    }
}
