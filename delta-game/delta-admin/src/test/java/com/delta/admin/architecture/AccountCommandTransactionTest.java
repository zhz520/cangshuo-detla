package com.delta.admin.architecture;

import com.delta.admin.MySqlTestSupport;
import com.delta.admin.controller.AdminPlayerController;
import com.delta.common.config.SecurityConfig;
import com.delta.common.enums.UserTypeEnum;
import com.delta.common.mybatis.handler.MetaObjectHandlerImpl;
import com.delta.common.security.filter.JwtAuthenticationFilter;
import com.delta.common.security.handler.*;
import com.delta.common.security.service.*;
import com.delta.common.tenant.TenantContext;
import com.delta.order.service.OrderService;
import com.delta.pay.service.*;
import com.delta.player.controller.PlayerController;
import com.delta.player.entity.Player;
import com.delta.player.service.*;
import com.delta.player.service.impl.PlayerServiceImpl;
import com.delta.system.service.*;
import com.delta.user.controller.*;
import com.delta.user.dto.PasswordLoginRequest;
import com.delta.user.service.*;
import com.delta.user.service.impl.UserServiceImpl;
import org.junit.jupiter.api.*;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Run unchanged against either implementation. All writes are to synthetic accounts in a QA schema. */
@SpringBootTest(classes=AccountCommandTransactionTest.Config.class, properties={
        "spring.profiles.active=test","spring.datasource.type=com.zaxxer.hikari.HikariDataSource",
        "spring.autoconfigure.exclude=com.alibaba.druid.spring.boot3.autoconfigure.DruidDataSourceAutoConfigure"})
@AutoConfigureMockMvc
class AccountCommandTransactionTest {
    @Configuration @EnableAutoConfiguration
    @MapperScan({"com.delta.user.mapper","com.delta.player.mapper","com.delta.common.mapper"})
    @Import({UserController.class, UserAuthController.class, PlayerController.class, AdminPlayerController.class,
            UserServiceImpl.class, PlayerServiceImpl.class, PlayerDepositService.class, WebLoginPolicy.class,
            MetaObjectHandlerImpl.class, SecurityConfig.class, JwtAuthenticationFilter.class,
            AccessDeniedHandlerImpl.class, AuthenticationEntryPointImpl.class})
    static class Config {}
    private static final boolean MYSQL = MySqlTestSupport.enabled("P2B_TAIL_MYSQL");
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry p) {
        p.add("spring.datasource.url", () -> MYSQL ? MySqlTestSupport.jdbcUrl("p2b_tail_qa")
                : "jdbc:h2:mem:account-command;MODE=MySQL;DB_CLOSE_DELAY=-1;NON_KEYWORDS=USER,LEVEL;LOCK_TIMEOUT=1000");
        p.add("spring.datasource.driver-class-name", () -> MYSQL ? "com.mysql.cj.jdbc.Driver" : "org.h2.Driver");
        p.add("spring.datasource.username", () -> MYSQL ? MySqlTestSupport.username() : "sa");
        p.add("spring.datasource.password", () -> MYSQL ? MySqlTestSupport.password() : "");
    }

    @Autowired UserController users;
    @Autowired UserAuthController auth;
    @Autowired PlayerController enrollment;
    @Autowired AdminPlayerController admin;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource ds;
    @Autowired PasswordEncoder encoder;
    @Autowired MockMvc mvc;
    @MockBean VerificationService otp;
    @MockBean RateLimitService limits;
    @MockBean TokenService tokens;
    @MockBean InviteController invites;
    @MockBean UserPasswordService passwords;
    @MockBean SysConfigService config;
    @MockBean WalletService wallets;
    @MockBean PlayerGovernanceService governance;
    @MockBean PlayerLevelService levels;
    @MockBean PlayerWalletService playerWallets;
    @MockBean PaymentService payments;
    @MockBean OrderService orders;
    @MockBean TransactionService ledger;
    @MockBean FeatureAuditService audits;
    @MockBean AdminService admins;

    private long id;
    private String oldPhone, newPhone, openid;
    private TenantContext.Scope tenant;

    @BeforeEach void fixture() throws Exception {
        var schema = new ClassPathResource("reward-schema.sql").getContentAsString(StandardCharsets.UTF_8);
        for (String table : new String[]{"user","player"}) {
            var ddl = Pattern.compile("(?ms)^CREATE TABLE `"+table+"` .*?;").matcher(schema);
            assertThat(ddl.find()).isTrue();
            jdbc.execute(ddl.group().replace("CREATE TABLE", "CREATE TABLE IF NOT EXISTS"));
        }
        if (!MYSQL) jdbc.execute("CREATE TABLE IF NOT EXISTS wechat_login_identity(app_id VARCHAR(64),user_id BIGINT,openid VARCHAR(128),legacy_phone_guard CHAR(64))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS payment(user_id BIGINT,biz_type VARCHAR(32),status VARCHAR(32),paid_at DATETIME)");
        oldPhone = phone(); newPhone = phone(); openid = "h5:" + oldPhone;
        jdbc.update("INSERT INTO `user`(openid,phone,auth_version) VALUES(?,?,3)",openid,oldPhone);
        id = jdbc.queryForObject("SELECT id FROM `user` WHERE openid=?", Long.class, openid);
        tenant = TenantContext.open("tail-qa");
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(
                Map.of("userId",id,"userType","USER"), null,"ROLE_USER"));
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext(); if (tenant!=null) tenant.close(); }
    private String phone() { return "13" + ThreadLocalRandom.current().nextLong(100_000_000L,1_000_000_000L); }
    private long linkedPlayer() {
        jdbc.update("INSERT INTO player(openid,phone) VALUES(?,?)",openid,oldPhone);
        return jdbc.queryForObject("SELECT id FROM player WHERE openid=?",Long.class,openid);
    }
    private void activeTenant() {
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
        assertThat(TenantContext.requireId()).isEqualTo("tail-qa");
    }
    private void locked(String table,long row) throws SQLException {
        activeTenant();
        if (!MYSQL) return; // H2 is not evidence for InnoDB locks.
        try (var other=ds.getConnection(); var probe=other.prepareStatement("SELECT id FROM `"+table+"` WHERE id=? FOR UPDATE NOWAIT")) {
            probe.setLong(1,row);
            var error=catchThrowableOfType(SQLException.class, probe::executeQuery);
            assertThat((Throwable) error).as("independent connection must be rejected by InnoDB NOWAIT").isNotNull();
            assertThat(error.getErrorCode()).isEqualTo(3572);
        }
    }

    @Test void passwordPolicyAndTokenIssuanceAreInsideTheLockedCommand() {
        var login=new PasswordLoginRequest();login.setPhone(oldPhone);login.setPassword("Correct-test-42");
        login.setCaptchaId("local");login.setCaptchaCode("1234");
        jdbc.update("UPDATE `user` SET password=? WHERE id=?",encoder.encode(login.getPassword()),id);
        when(config.getConfigValue("auth.password.enabled","true")).thenAnswer(i->{ activeTenant(); return "true"; });
        when(tokens.createToken(id,UserTypeEnum.USER)).thenAnswer(i->{ locked("user",id);return "local-result"; });
        var servlet=new MockHttpServletRequest();servlet.setRemoteAddr("127.0.0.1");
        assertThat(auth.passwordLogin(login,servlet).getData().getToken()).isEqualTo("local-result");
        var order=inOrder(limits,otp,tokens);
        order.verify(limits).check("user-password-ip:127.0.0.1",50,600);
        order.verify(limits).check("user-password-phone:"+oldPhone,10,600);
        order.verify(otp).verifyLoginCaptcha("local","1234","127.0.0.1");order.verify(tokens).createToken(id,UserTypeEnum.USER);
    }

    @Test void oldSessionCannotClaimHistoricalAccountWithANewPhoneAlone() {
        jdbc.update("UPDATE `user` SET phone='' WHERE id=?",id);
        jdbc.update("INSERT INTO wechat_login_identity(app_id,user_id,openid,legacy_phone_guard) VALUES('fixture-manual',?,?,'BLOCKED')",id,openid);
        assertThat(users.bindPhone(Map.of("phone",newPhone,"requestId","new","code","2")).getCode()).isEqualTo(409);
        verifyNoInteractions(otp);
        assertThat(jdbc.queryForObject("SELECT phone FROM `user` WHERE id=?",String.class,id)).isEmpty();
    }

    @Test void bindUsesBothScopedProofsAndRollsBackPlayerSyncOnUserConflict() {
        long player=linkedPlayer();
        jdbc.update("INSERT INTO `user`(openid,phone) VALUES(?,?)","h5:"+newPhone,phone());
        var payload=Map.of("phone",newPhone,"oldRequestId","old","oldCode","1","requestId","new","code","2","userId","0");
        doAnswer(i->{locked("user",id);return null;}).when(otp).verify(oldPhone,"BIND_OLD",""+id,"old","1");
        assertThatThrownBy(()->users.bindPhone(payload)).isInstanceOf(DataIntegrityViolationException.class);
        var order=inOrder(otp);order.verify(otp).verify(oldPhone,"BIND_OLD",""+id,"old","1");
        order.verify(otp).verify(newPhone,"BIND_NEW",""+id,"new","2");
        assertThat(jdbc.queryForObject("SELECT phone FROM player WHERE id=?",String.class,player)).isEqualTo(oldPhone);
        assertThat(jdbc.queryForObject("SELECT auth_version FROM `user` WHERE id=?",Long.class,id)).isEqualTo(3);
        String available=phone();
        assertThat(users.bindPhone(Map.of("phone",available,"oldRequestId","old","oldCode","1","requestId","new","code","2")).getCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT openid FROM player WHERE id=?",String.class,player)).isEqualTo("h5:"+available);
        assertThat(jdbc.queryForObject("SELECT auth_version FROM `user` WHERE id=?",Long.class,id)).isEqualTo(4);
    }

    @Test void enrollmentUsesReadCommittedAndServerReceiptNotClientReceipt() throws Exception {
        var player=new Player();player.setPrivacyAccepted(true);player.setRealName("测试");player.setNickname("测试");
        player.setAvatar("/file/test.png");player.setDepositPaymentNo("client-supplied");
        when(config.getConfigValue("player.deposit_mode","NONE")).thenReturn("REQUIRED");
        when(payments.playerDepositRequiredAmount(id)).thenAnswer(i->{
            locked("user",id);
            assertThat(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()).isEqualTo(Connection.TRANSACTION_READ_COMMITTED);
            return BigDecimal.TEN;
        });
        when(payments.latestPaidPlayerDepositNo(id)).thenReturn("server-receipt");
        when(payments.playerDepositPaidAmount(id)).thenReturn(BigDecimal.ONE,BigDecimal.TEN);
        assertThat(enrollment.apply(player).getCode()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM player WHERE openid=?",Integer.class,openid)).isZero();
        assertThat(enrollment.apply(player).getCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT deposit_payment_no FROM player WHERE openid=?",String.class,openid)).isEqualTo("server-receipt");
    }

    @Test void depositOverrideWriteAndReadbackAreAtomic() {
        long player=linkedPlayer();
        jdbc.update("UPDATE player SET deposit_override_amount=5 WHERE id=?",player);
        when(payments.playerDepositRequiredAmount(id)).thenAnswer(i->{locked("player",player);throw new IllegalStateException("readback failed");});
        assertThatThrownBy(()->admin.setDepositAmount(player,new AdminPlayerController.DepositAmountRequest(new BigDecimal("10.125"))))
                .isInstanceOf(IllegalStateException.class).hasMessage("readback failed");
        assertThat(jdbc.queryForObject("SELECT deposit_override_amount FROM player WHERE id=?",BigDecimal.class,player)).isEqualByComparingTo("5");
        doReturn(BigDecimal.TEN).when(payments).playerDepositRequiredAmount(id);
        assertThat(admin.setDepositAmount(player,new AdminPlayerController.DepositAmountRequest(new BigDecimal("10.125"))).getData().overrideAmount()).isEqualByComparingTo("10.13");
        assertThat(admin.setDepositAmount(player,null).getData().overrideAmount()).isNull();
    }

    @Test void wrongHttpRolesCannotMutateDepositOrBindPhone() throws Exception {
        mvc.perform(put("/admin/player/1/deposit-amount").with(user("staff").roles("CS"))
                .contentType("application/json").content("{\"amount\":0}")).andExpect(status().isForbidden());
        mvc.perform(put("/user/phone").with(user("player").roles("PLAYER"))
                .contentType("application/json").content("{}")).andExpect(status().isForbidden());
        verifyNoInteractions(payments,otp);
    }
}
