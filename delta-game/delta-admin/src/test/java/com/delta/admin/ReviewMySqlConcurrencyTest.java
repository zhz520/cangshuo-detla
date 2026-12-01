package com.delta.admin;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.delta.common.exception.BusinessException;
import com.delta.common.membership.CustomerMembershipQuery;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantProperties;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.TenantRoutingDataSource;
import com.delta.order.dto.AdminReviewFilter;
import com.delta.order.dto.AdminReviewWriteRequest;
import com.delta.order.mapper.ReviewMapper;
import com.delta.order.service.ReviewService;
import com.delta.order.service.impl.ReviewServiceImpl;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import org.springframework.transaction.annotation.EnableTransactionManagement;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Use only with a disposable MySQL on loopback, initialized with the two review_qa_* schemas. */
@EnabledIfEnvironmentVariable(named = "DELTA_REVIEW_QA_MYSQL_PORT", matches = "[0-9]{1,5}")
class ReviewMySqlConcurrencyTest {
    @EnableTransactionManagement
    static class Transactions {}

    @Test
    void realMysqlSerializesConcurrentParentChangesAndScopesAllStaffWrites() throws Exception {
        var alpha = fixture("review_qa_alpha");
        var beta = fixture("review_qa_beta");
        var routing = new TenantRoutingDataSource(Map.of("site-a", alpha.getDataSource(), "site-b", beta.getDataSource()));
        try (var ctx = services(routing)) {
            ReviewService svc = ctx.getBean(ReviewService.class);
            var pool = Executors.newFixedThreadPool(2);
            var start = new CountDownLatch(1);
            try {
                var first = pool.submit(() -> {
                    start.await();
                    return TenantContext.callAs("site-a", () -> {
                        authenticate("site-a");
                        try {
                            for (int i = 0; i < 5; i++) svc.createAdminReview(review(1, 2));
                            return null;
                        } finally {
                            SecurityContextHolder.clearContext();
                        }
                    });
                });
                var second = pool.submit(() -> {
                    start.await();
                    return TenantContext.callAs("site-a", () -> {
                        authenticate("site-a");
                        try {
                            for (int i = 0; i < 5; i++) svc.createAdminReview(review(1, 4));
                            return null;
                        } finally {
                            SecurityContextHolder.clearContext();
                        }
                    });
                });
                start.countDown();
                first.get(20, TimeUnit.SECONDS);
                second.get(20, TimeUnit.SECONDS);
            } finally {
                pool.shutdownNow();
            }

            stats(alpha, 1, 10, "3.00");
            stats(beta, 1, 0, "0.00");
            assertThat(alpha.queryForObject("SELECT COUNT(*) FROM operation_log", Integer.class)).isEqualTo(10);
            List<Long> ids = alpha.queryForList("SELECT id FROM review ORDER BY id", Long.class);
            TenantContext.runAs("site-b", () -> {
                authenticate("site-a");
                try {
                    var criteria = new AdminReviewFilter(null, null, null, null, null, null, null);
                    assertThatThrownBy(() -> svc.adminReviews(criteria, 1, 10)).isInstanceOf(BusinessException.class);
                    assertThatThrownBy(() -> svc.createAdminReview(review(1, 4))).isInstanceOf(BusinessException.class);
                    assertThatThrownBy(() -> svc.updateAdminReview(ids.get(0), review(1, 4))).isInstanceOf(BusinessException.class);
                    assertThatThrownBy(() -> svc.deleteAdminReviews(List.of(ids.get(0)))).isInstanceOf(BusinessException.class);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });

            TenantContext.runAs("site-a", () -> {
                authenticate("site-a");
                try {
                    for (Long id : ids) svc.updateAdminReview(id, review(2, 5));
                    svc.deleteAdminReviews(ids.subList(0, 5));
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
            stats(alpha, 1, 0, "0.00");
            stats(alpha, 2, 5, "5.00");
            assertThat(alpha.queryForObject("SELECT COUNT(*) FROM operation_log", Integer.class)).isEqualTo(25);
            assertThat(beta.queryForObject("SELECT COUNT(*) FROM operation_log", Integer.class)).isZero();
        }
    }

    private AnnotationConfigApplicationContext services(TenantRoutingDataSource routing) throws Exception {
        var config = new MybatisConfiguration();
        config.setMapUnderscoreToCamelCase(true);
        var factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(routing);
        factory.setConfiguration(config);
        var session = factory.getObject();
        session.getConfiguration().addMapper(ReviewMapper.class);
        var mapper = new SqlSessionTemplate(session).getMapper(ReviewMapper.class);
        var ctx = new AnnotationConfigApplicationContext();
        ctx.register(Transactions.class);
        ctx.registerBean(DataSourceTransactionManager.class, () -> new DataSourceTransactionManager(routing));
        ctx.registerBean(ReviewMapper.class, () -> mapper);
        ctx.registerBean(ReviewServiceImpl.class, () -> {
            var props = new TenantProperties();
            props.setEnabled(true);
            var a = new TenantProperties.Tenant();
            a.setHosts(List.of("site-a.test"));
            var b = new TenantProperties.Tenant();
            b.setHosts(List.of("site-b.test"));
            props.setTenants(Map.of("site-a", a, "site-b", b));
            return new ReviewServiceImpl(new TenantRegistry(props), new CustomerMembershipQuery(new JdbcTemplate(routing)));
        });
        ctx.refresh();
        return ctx;
    }

    private JdbcTemplate fixture(String name) {
        String dsn = "jdbc:mysql://127.0.0.1:" + System.getenv("DELTA_REVIEW_QA_MYSQL_PORT")
                + "/" + name + "?sslMode=DISABLED&allowPublicKeyRetrieval=true";
        var ds = new DriverManagerDataSource(dsn, "root", "review-qa-only");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("CREATE TABLE review(id BIGINT AUTO_INCREMENT PRIMARY KEY,order_id BIGINT NOT NULL UNIQUE,"
                + "user_id BIGINT NOT NULL,product_id BIGINT NOT NULL,player_id BIGINT NOT NULL,"
                + "rating TINYINT NOT NULL,content VARCHAR(500),images VARCHAR(4096),display_nickname VARCHAR(100),"
                + "anonymous TINYINT NOT NULL DEFAULT 0,deleted TINYINT NOT NULL DEFAULT 0,created_at DATETIME NOT NULL,"
                + "INDEX(product_id),INDEX(player_id)) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE operation_log(id BIGINT AUTO_INCREMENT PRIMARY KEY,module VARCHAR(50),operation VARCHAR(50),"
                + "operator_type VARCHAR(20),operator_id BIGINT,target_type VARCHAR(50),target_id BIGINT) ENGINE=InnoDB");
        for (String table : List.of("player","product")) {
            jdbc.execute("CREATE TABLE " + table + "(id BIGINT PRIMARY KEY,deleted TINYINT NOT NULL DEFAULT 0,"
                    + "avg_rating DECIMAL(3,2) NOT NULL DEFAULT 0,review_count INT NOT NULL DEFAULT 0) ENGINE=InnoDB");
            jdbc.update("INSERT INTO " + table + "(id) VALUES(1),(2)");
        }
        return jdbc;
    }

    private static void stats(JdbcTemplate jdbc, long id, int count, String average) {
        for (String table : List.of("player","product")) {
            assertThat(jdbc.queryForObject("SELECT review_count FROM " + table + " WHERE id=?", Integer.class, id)).isEqualTo(count);
            assertThat(jdbc.queryForObject("SELECT avg_rating FROM " + table + " WHERE id=?", java.math.BigDecimal.class, id))
                    .isEqualByComparingTo(average);
        }
    }

    private static AdminReviewWriteRequest review(long parentId, int rating) {
        return new AdminReviewWriteRequest(parentId, parentId, null, "合成昵称", rating, "合成评价",
                null, false, LocalDateTime.of(2026, 11, 20, 12, 0));
    }

    private static void authenticate(String tenantId) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                Map.of("userType","CS","userId",7L,"tenantId",tenantId),null,List.of()));
    }
}
