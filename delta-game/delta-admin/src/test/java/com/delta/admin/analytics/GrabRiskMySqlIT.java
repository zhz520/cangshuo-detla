package com.delta.admin.analytics;

import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.StaffPermissions;
import com.delta.marketing.controller.GrabRiskController;
import com.delta.marketing.dto.GrabRiskDto.*;
import com.delta.marketing.service.*;
import org.junit.jupiter.api.*;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import javax.sql.DataSource;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

class GrabRiskMySqlIT {
    private static final long PLAYER = 135040101L, ORDER = 135040102L, CREATOR = 135040103L, REVIEWER = 135040104L;
    private JdbcTemplate jdbc;
    private GrabRiskEventWriter writer;
    private DataSource ds;
    private GrabRiskController api;

    @BeforeEach void init() {
        ds = OpsAnalyticsFixture.dataSource();
        jdbc = new JdbcTemplate(ds);
        api = controller(jdbc);
        writer = new GrabRiskEventWriter(jdbc);
        jdbc.update("INSERT INTO player(id,openid,nickname) VALUES(?, 'fixture-risk-135040101','risk fixture')", PLAYER);
        login(CREATOR);
    }

    private GrabRiskController controller(JdbcTemplate db) {
        var service = new GrabRiskService(db,new GrabRiskAccess(new StaffPermissions(jdbc)));
        var proxy = new ProxyFactory(service);
        proxy.addAdvice(new TransactionInterceptor(new DataSourceTransactionManager(ds),new AnnotationTransactionAttributeSource()));
        return new GrabRiskController((GrabRiskService) proxy.getProxy());
    }

    private static void login(long id) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userType","ADMIN","userId",id),null,List.of()));
    }

    @AfterEach void clean() {
        SecurityContextHolder.clearContext();
        jdbc.update("DELETE FROM operation_log WHERE module='grab-risk' AND operator_id IN (?,?)",CREATOR,REVIEWER);
        jdbc.update("DELETE FROM grab_risk_event WHERE player_id=?",PLAYER);
        jdbc.update("DELETE FROM grab_risk_whitelist WHERE player_id=?",PLAYER);
        jdbc.update("DELETE FROM player WHERE id=? AND openid='fixture-risk-135040101'",PLAYER);
    }

    private static LocalDateTime now() { return LocalDateTime.now(ZoneId.of("Asia/Shanghai")); }
    private List<GrabRiskEvent> rows(Status status) { return api.listGrabRiskEvents(1,100,PLAYER,status,null).getData().records(); }
    private int countAudit(String operation) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM operation_log WHERE module='grab-risk' AND operation=? AND operator_id IN (?,?)",
                Integer.class,operation,CREATOR,REVIEWER);
    }
    private static void rejected(Runnable action, int code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(code));
    }

    @Test void finiteWindowsAreClassifiedAtObservationTimeAndMutationsAreAudited() {
        var before = api.getGrabRiskOverview().getData();
        var end = now().plusHours(1).withNano(0);
        rejected(() -> api.createGrabRiskWhitelist(new GrabRiskCreate(PLAYER,now().minusSeconds(2),"past")),400);
        rejected(() -> api.createGrabRiskWhitelist(new GrabRiskCreate(PLAYER,now().plusDays(31),"too long")),400);
        rejected(() -> api.createGrabRiskWhitelist(new GrabRiskCreate(PLAYER+999,end,"unknown")),404);
        var rule = api.createGrabRiskWhitelist(new GrabRiskCreate(PLAYER,end,"initial")).getData();
        assertThat(rule.createdBy()).isEqualTo(CREATOR);
        assertThat(api.getGrabRiskOverview().getData().activeWhitelist()).isEqualTo(before.activeWhitelist()+1);
        rejected(() -> api.createGrabRiskWhitelist(new GrabRiskCreate(PLAYER,end,"duplicate")),409);

        var firstStart = jdbc.queryForObject("SELECT starts_at FROM grab_risk_whitelist WHERE id=?",LocalDateTime.class,rule.id());
        login(REVIEWER);
        var edited = api.updateGrabRiskWhitelist(rule.id(),new GrabRiskEdit(end.plusHours(1),"adjusted")).getData();
        assertThat(edited.id()).isEqualTo(rule.id());
        assertThat(edited.createdBy()).isEqualTo(CREATOR);
        api.revokeGrabRiskWhitelist(rule.id());
        rejected(() -> api.updateGrabRiskWhitelist(rule.id(),new GrabRiskEdit(end,"deleted")),404);
        assertThat(api.listGrabRiskWhitelist(1,20,PLAYER,false).getData().records()).isEmpty();
        var archived = api.listGrabRiskWhitelist(1,20,PLAYER,true).getData().records();
        assertThat(archived).hasSize(1);
        assertThat(archived.get(0).revokedBy()).isEqualTo(REVIEWER);
        assertThat(archived.get(0).revokedAt()).isNotNull();
        assertThat(archived.get(0).active()).isFalse();

        // Delayed delivery before/during/at the end of a now-closed rule; no Redis or order mutations.
        writer.record(PLAYER,ORDER,EventType.VERIFY_RATE_LIMITED,firstStart.minusNanos(1000));
        writer.record(PLAYER,ORDER,EventType.CAPTCHA_REJECTED,firstStart);
        writer.record(PLAYER,ORDER,EventType.CAPTCHA_REJECTED,archived.get(0).revokedAt());
        assertThat(rows(Status.OPEN)).hasSize(3);
        var hits = rows(Status.OPEN).stream().filter(GrabRiskEvent::whitelistHit).toList();
        assertThat(hits).singleElement().satisfies(e -> {
            assertThat(e.mode()).isEqualTo(Mode.OBSERVE); assertThat(e.orderId()).isEqualTo(ORDER);
            api.reviewGrabRiskEvent(e.id(),new GrabRiskReview(Decision.CONFIRMED,"confirmed after manual review"));
        });
        assertThat(rows(Status.CONFIRMED).get(0).whitelistHit()).isTrue();
        var overview = api.getGrabRiskOverview().getData();
        var byReason = overview.byReason().stream().collect(java.util.stream.Collectors.toMap(GrabRiskReasonCount::reason,GrabRiskReasonCount::count));
        var oldReasons = before.byReason().stream().collect(java.util.stream.Collectors.toMap(GrabRiskReasonCount::reason,GrabRiskReasonCount::count));
        assertThat(byReason.get(EventType.CAPTCHA_REJECTED)).isEqualTo(oldReasons.getOrDefault(EventType.CAPTCHA_REJECTED,0L)+2);
        assertThat(byReason.get(EventType.VERIFY_RATE_LIMITED)).isEqualTo(oldReasons.getOrDefault(EventType.VERIFY_RATE_LIMITED,0L)+1);
        assertThat(overview.byReason()).isSortedAccordingTo(java.util.Comparator.comparingLong(GrabRiskReasonCount::count)
                .reversed().thenComparing(b -> b.reason().name()));
        var filtered = api.listGrabRiskEvents(1,1,PLAYER,Status.OPEN,EventType.CAPTCHA_REJECTED).getData();
        assertThat(filtered.total()).isOne();
        assertThat(filtered.records().get(0).whitelistHit()).isFalse();
        assertThat(api.listGrabRiskEvents(1,1,PLAYER,Status.CONFIRMED,EventType.VERIFY_RATE_LIMITED).getData().records()).isEmpty();
        assertThat(api.listGrabRiskEvents(1,100,PLAYER+99,null,EventType.CAPTCHA_REJECTED).getData().total()).isZero();
        assertThat(overview.totalEvents()).isEqualTo(before.totalEvents()+3);
        assertThat(overview.openEvents()).isEqualTo(before.openEvents()+2);
        assertThat(overview.whitelistedEvents()).isEqualTo(before.whitelistedEvents()+1);
        assertThat(overview.activeWhitelist()).isEqualTo(before.activeWhitelist());
        for (String op : List.of("CREATE","UPDATE","DELETE")) assertThat(countAudit(op)).isOne();
    }

    @Test void expiryIsExclusiveAndRenewalDoesNotBackdateCoverage() {
        var end = now().minusHours(1);
        jdbc.update("INSERT INTO grab_risk_whitelist(player_id,created_by,starts_at,expires_at,reason) VALUES(?,?,?,?,?)",
                PLAYER,CREATOR,end.minusHours(1),end,"expired fixture");
        assertThat(api.listGrabRiskWhitelist(1,20,PLAYER,false).getData().records().get(0).active()).isFalse();
        var replacement = api.createGrabRiskWhitelist(new GrabRiskCreate(PLAYER,now().plusHours(1).withNano(0),"new window")).getData();
        writer.record(PLAYER,ORDER,EventType.CHALLENGE_RATE_LIMITED,end.minusSeconds(1));
        writer.record(PLAYER,ORDER,EventType.CHALLENGE_RATE_LIMITED,end);
        assertThat(rows(Status.OPEN)).extracting(GrabRiskEvent::whitelistHit).containsExactly(false,true);
        assertThat(api.listGrabRiskWhitelist(1,20,PLAYER,false).getData().records()).containsExactly(replacement);
    }

    @Test void concurrentReviewChangesOnceAndAuditCommitsInSameTransaction() throws Exception {
        writer.record(PLAYER,ORDER,EventType.CAPTCHA_REJECTED,now());
        long id = rows(Status.OPEN).get(0).id();
        var start = new CountDownLatch(1);
        Callable<Integer> review = () -> {
            login(REVIEWER);
            try {
                start.await(3,TimeUnit.SECONDS);
                return api.reviewGrabRiskEvent(id,new GrabRiskReview(Decision.DISMISSED,"two reviewers")).getCode();
            } catch (BusinessException denied) { return denied.getCode(); }
            finally { SecurityContextHolder.clearContext(); }
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(review); var b = pool.submit(review);
            start.countDown();
            assertThat(List.of(a.get(10,TimeUnit.SECONDS),b.get(10,TimeUnit.SECONDS))).containsExactlyInAnyOrder(200,409);
        } finally { pool.shutdownNow(); }
        assertThat(countAudit("REVIEW")).isOne();
        assertThat(rows(Status.DISMISSED)).singleElement().satisfies(e -> {
            assertThat(e.reviewedBy()).isEqualTo(REVIEWER); assertThat(e.reviewedAt()).isNotNull();
            assertThat(e.note()).isEqualTo("two reviewers");
        });
    }

    @Test void auditInsertFailureRollsBackRealEventAndWhitelistChanges() {
        // Inject only the failing audit statement; all domain SQL uses the owned MySQL and Spring transaction proxy.
        var failed = controller(new JdbcTemplate(ds) {
            @Override public int update(String sql, Object... args) {
                if (sql.startsWith("INSERT INTO operation_log")) throw new IllegalStateException("fixture audit unavailable");
                return super.update(sql,args);
            }
        });
        writer.record(PLAYER,ORDER,EventType.CAPTCHA_REJECTED,now());
        long id = rows(Status.OPEN).get(0).id();
        assertThatIllegalStateException().isThrownBy(() -> failed.reviewGrabRiskEvent(id,new GrabRiskReview(Decision.CONFIRMED,"review")));
        assertThat(rows(Status.OPEN)).hasSize(1);
        var future = now().plusHours(2).withNano(0);
        var data = new GrabRiskCreate(PLAYER,future,"fixture");
        assertThatIllegalStateException().isThrownBy(() -> failed.createGrabRiskWhitelist(data));
        assertThat(api.listGrabRiskWhitelist(1,20,PLAYER,true).getData().total()).isZero();
        var rule = api.createGrabRiskWhitelist(data).getData();
        assertThatIllegalStateException().isThrownBy(() -> failed.updateGrabRiskWhitelist(rule.id(),new GrabRiskEdit(future,"revised")));
        assertThatIllegalStateException().isThrownBy(() -> failed.revokeGrabRiskWhitelist(rule.id()));
        assertThat(api.listGrabRiskWhitelist(1,20,PLAYER,true).getData().records()).containsExactly(rule);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM grab_risk_whitelist WHERE player_id=?",Long.class,PLAYER)).isOne();
        assertThat(countAudit("REVIEW")).isZero();
    }
}
