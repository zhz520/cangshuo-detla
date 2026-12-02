package com.delta.admin;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.delta.admin.analytics.OpsAnalyticsFixture;
import com.delta.common.exception.BusinessException;
import com.delta.marketing.reward.Reward;
import com.delta.marketing.reward.RewardService;
import com.delta.order.service.impl.OrderServiceImpl;
import com.delta.pay.service.impl.TransactionServiceImpl;
import com.delta.player.service.impl.PlayerServiceImpl;
import com.delta.player.service.impl.PlayerWalletServiceImpl;
import com.delta.system.service.*;
import com.delta.system.service.impl.OperationLogServiceImpl;
import com.delta.system.service.impl.SysConfigServiceImpl;
import com.delta.user.service.impl.UserServiceImpl;
import com.delta.user.service.impl.WalletServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

/** Run via src/test/python/reward_mysql_gate.py. Keep all committed postings for the final 12-check audit. */
@SpringJUnitConfig(RewardFundsMySqlIT.Config.class)
@Execution(ExecutionMode.SAME_THREAD)
@MockitoBean(types = {com.delta.common.redis.service.RedisService.class, com.delta.common.chat.service.ChatSessionService.class,
        org.springframework.data.redis.core.StringRedisTemplate.class, com.delta.common.security.service.VerificationService.class,
        com.delta.product.service.ProductService.class, com.delta.product.service.ProductSkuService.class,
        com.delta.common.order.SkuStock.class, com.delta.order.service.OrderPricingService.class,
        com.delta.order.service.CouponRedemptionService.class, com.delta.order.service.OrderProgressService.class,
        com.delta.order.service.OrderPlayerService.class})
class RewardFundsMySqlIT {
    @Configuration(proxyBeanMethods=false)
    @EnableTransactionManagement(proxyTargetClass=true)
    @MapperScan({"com.delta.marketing.mapper","com.delta.player.mapper","com.delta.order.mapper",
            "com.delta.pay.mapper","com.delta.user.mapper","com.delta.common.mapper","com.delta.system.mapper"})
    @Import({RewardService.class, RewardGrabRulesService.class, FeatureAuditService.class, OperationLogServiceImpl.class,
            SysConfigServiceImpl.class, WalletServiceImpl.class, PlayerWalletServiceImpl.class, UserServiceImpl.class,
            PlayerServiceImpl.class, OrderServiceImpl.class, TransactionServiceImpl.class})
    static class Config {
        @Bean DataSource dataSource() { return OpsAnalyticsFixture.dataSource(); }
        @Bean JdbcTemplate jdbc(DataSource db) { return new JdbcTemplate(db); }
        @Bean ObjectMapper json() { return new ObjectMapper(); }
        @Bean DataSourceTransactionManager tx(DataSource db) { return new DataSourceTransactionManager(db); }
        @Bean SqlSessionFactory factory(DataSource db) throws Exception {
            var cfg=new MybatisConfiguration();
            cfg.setMapUnderscoreToCamelCase(true);
            var factory=new MybatisSqlSessionFactoryBean();
            factory.setConfiguration(cfg);
            factory.setDataSource(db);
            return factory.getObject();
        }
    }

    @Autowired JdbcTemplate db;
    @Autowired RewardService rewards;
    @Autowired RewardGrabRulesService settings;

    @BeforeEach void verifyDatabase() {
        assertThat(db.queryForObject("SELECT VERSION()",String.class)).startsWith("8.4.");
        assertThat(db.queryForObject("SELECT DATABASE()",String.class)).isEqualTo(System.getenv("OPS_QA_SCHEMA"));
        assertThat(db.queryForObject("SELECT SUBSTRING_INDEX(CURRENT_USER(),'@',1)",String.class)).isEqualTo("ops_fixture");
        assertThat(count("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE() AND engine='InnoDB' "
                +"AND table_name IN ('order','player_reward','wallet','player_wallet','transaction')")).isEqualTo(5);
        rules(true,"0",5);
    }
    void rules(boolean on,String percent,int cap) {
        settings.save(new RewardGrabRulesService.Rules(on,new BigDecimal("1"),new BigDecimal("200"),30,10,cap,5,
                new BigDecimal(percent),120,5,10));
    }
    void customer(long id) {
        db.update("INSERT INTO `user`(id,openid,status) VALUES(?,?,1)",id,"qa-c"+id);
        db.update("INSERT INTO wallet(user_id,balance) VALUES(?,100)",id);
        db.update("INSERT INTO `transaction`(user_id,user_type,type,amount,balance_before,balance_after) VALUES(?,'USER','RECHARGE',100,0,100)",id);
    }
    void player(long id) {
        db.update("INSERT INTO player(id,openid,status) VALUES(?,?,'ACTIVE')",id,"qa-p"+id);
        db.update("INSERT INTO player_wallet(player_id,balance,total_income) VALUES(?,0,0)",id);
    }
    void order(long id,long user,long player) {
        db.update("INSERT INTO `order`(id,order_no,user_id,product_id,product_name,game_account,amount,status,player_id,complete_time) "
                +"VALUES(?,?,?,1,'fixture','fixture',50,'CONFIRMED',?,NOW())",id,"QA-R-"+id,user,player);
    }
    int count(String sql,Object... args) { return db.queryForObject(sql,Integer.class,args); }
    void money(String value,String query,Object... args) {
        assertThat(db.queryForObject(query,BigDecimal.class,args)).isEqualByComparingTo(value);
    }
    void balances(long user,long player,String sent,String received) {
        money(sent,"SELECT balance FROM wallet WHERE user_id=?",user);
        money(received,"SELECT balance FROM player_wallet WHERE player_id=?",player);
    }
    static <T> List<T> race(Callable<T> first,Callable<T> second) throws Exception {
        var gate=new CyclicBarrier(2);
        var pool=Executors.newFixedThreadPool(2);
        try {
            var a=pool.submit(()->{gate.await(10,TimeUnit.SECONDS);return first.call();});
            var b=pool.submit(()->{gate.await(10,TimeUnit.SECONDS);return second.call();});
            return List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS));
        } finally { pool.shutdownNow(); }
    }
    Reward pay(long ord,long user,String amount,String key,String note) {
        return rewards.pay(ord,user,new BigDecimal(amount),key,note);
    }
    @Test void concurrentRetriesShareReceiptAndPayloadConflictsNeverDebitAgain() throws Exception {
        long u=136001,p=136002,o=1360001;
        customer(u);player(p);order(o,u,p);order(o+1,u,p);
        rules(true,"12.50",5);
        var key="reward-qa-idempotency";
        var result=race(()->pay(o,u,"10.04",key," note "),()->pay(o,u,"10.04",key,"note"));
        assertThat(result.get(0).getId()).isEqualTo(result.get(1).getId());
        assertThat(result.get(0).getFee()).isEqualByComparingTo("1.26"); // 1.255, HALF_UP
        assertThat(result.get(0).getIncome()).isEqualByComparingTo("8.78");
        rules(false,"50",5);
        assertThat(pay(o,u,"10.04",key,"note").getFeePercent()).isEqualByComparingTo("12.50");
        for (Runnable change : List.<Runnable>of(()->pay(o,u,"10.05",key,"note"),()->pay(o,u,"10.04",key,"new note"),
                ()->pay(o+1,u,"10.04",key,"note"),()->pay(o,u,"10.04",key+"-other","note"))) {
            assertThatThrownBy(change::run).isInstanceOfSatisfying(BusinessException.class,e->assertThat(e.getCode()).isEqualTo(409));
        }
        assertThat(rewards.options(o+1,u)).containsEntry("eligible",false).containsEntry("reason","打赏功能暂未开启");
        balances(u,p,"89.96","8.78");
        money("8.78","SELECT total_income FROM player_wallet WHERE player_id=?",p);
        money("50","SELECT amount FROM `order` WHERE id=?",o);
        assertThat(count("SELECT COUNT(*) FROM `transaction` WHERE related_order_id=?",o)).isEqualTo(2);
    }

    String attempt(long ord,long u,String amount) {
        try { pay(ord,u,amount,"reward-qa-attempt-"+ord,null);return "paid"; }
        catch(BusinessException e) { return e.getMessage(); }
    }
    @Test void parallelCustomersCannotPassTheSamePlayerDailyCap() throws Exception {
        long u=136011,p=136013,o=1360011;
        customer(u);customer(u+1);player(p);order(o,u,p);order(o+1,u+1,p);
        rules(true,"5",1);
        assertThat(race(()->attempt(o,u,"10"),()->attempt(o+1,u+1,"10")))
                .containsExactlyInAnyOrder("paid","该打手今日接收打赏次数已达上限");
        money("190","SELECT SUM(balance) FROM wallet WHERE user_id IN (?,?)",u,u+1);
        money("9.50","SELECT balance FROM player_wallet WHERE player_id=?",p);
        assertThat(count("SELECT COUNT(*) FROM player_reward WHERE player_id=?",p)).isOne();
        assertThat(count("SELECT COUNT(*) FROM `transaction` WHERE related_order_id IN (?,?)",o,o+1)).isEqualTo(2);
    }
    @Test void parallelOrdersCannotOverspendOneWallet() throws Exception {
        long u=136021,p=136022,o=1360021;
        customer(u);player(p);player(p+1);order(o,u,p);order(o+1,u,p+1);
        assertThat(race(()->attempt(o,u,"70"),()->attempt(o+1,u,"70"))).containsExactlyInAnyOrder("paid","余额不足，请先充值");
        money("30","SELECT balance FROM wallet WHERE user_id=?",u);
        money("70","SELECT SUM(balance) FROM player_wallet WHERE player_id IN (?,?)",p,p+1);
        assertThat(count("SELECT COUNT(*) FROM player_reward WHERE user_id=?",u)).isOne();
    }
    @Test void rejectedSecondLedgerInsertRollsBackFirstInsertReceiptAndBothWallets() {
        long u=136031,p=136032,o=1360999;
        customer(u);player(p);order(o,u,p);
        assertThatThrownBy(()->pay(o,u,"25","reward-qa-rollback",null))
                .isInstanceOf(DataAccessException.class).hasStackTraceContaining("qa_reject_income");
        balances(u,p,"100","0");
        money("0","SELECT total_income FROM player_wallet WHERE player_id=?",p);
        assertThat(count("SELECT COUNT(*) FROM player_reward WHERE order_id=?",o)).isZero();
        assertThat(count("SELECT COUNT(*) FROM `transaction` WHERE related_order_id=?",o)).isZero();
    }

    @Test void sharedKeyAcrossParallelOrdersIsUniquePerBuyerNotGlobal() throws Exception {
        long u=136051,p=136053,o=1360051;
        customer(u);customer(u+1);player(p);
        order(o,u,p);order(o+1,u,p);order(o+2,u+1,p);
        var key="reward-qa-collision";
        java.util.function.LongFunction<String> submit=id->{
            try { pay(id,u,"1",key,null); return "paid"; }
            catch(BusinessException e) { return "denied:"+e.getCode(); }
        };
        assertThat(race(()->submit.apply(o),()->submit.apply(o+1))).containsExactlyInAnyOrder("paid","denied:409");
        assertThat(pay(o+2,u+1,"1",key,null).getStatus()).isEqualTo("PAID");
        balances(u,p,"99","2");
        money("99","SELECT balance FROM wallet WHERE user_id=?",u+1);
        assertThat(count("SELECT COUNT(*) FROM player_reward WHERE request_id=?",key)).isEqualTo(2);
    }
    @Test void hundredPercentFeeKeepsZeroNetLegAndPreservesConservation() {
        long u=136061,p=136062,o=1360061;
        customer(u);player(p);order(o,u,p);
        rules(true,"100",1);
        var r=pay(o,u,"1","reward-qa-zero-net",null);
        assertThat(r.getFee()).isEqualByComparingTo("1");
        assertThat(r.getIncome()).isEqualByComparingTo("0");
        balances(u,p,"99","0");
        money("0","SELECT amount FROM `transaction` WHERE type='REWARD_INCOME' AND related_order_id=?",o);
    }
    Reward reverse(long reward) {
        var auth=new UsernamePasswordAuthenticationToken(Map.of("userId",1L,"userType","ADMIN"),null);
        SecurityContextHolder.getContext().setAuthentication(auth);
        try { return rewards.reverse(reward,1L,"fixture"); } finally { SecurityContextHolder.clearContext(); }
    }
    @Test void concurrentReversalsUseOriginalFeeAndRestoreWalletsExactlyOnce() throws Exception {
        long u=136041,p=136042,o=1360041;
        customer(u);player(p);order(o,u,p);
        rules(true,"10",5);
        var r=pay(o,u,"40","reward-qa-reversal",null);
        rules(true,"0",5);
        for(var outcome:race(()->reverse(r.getId()),()->reverse(r.getId())))
            assertThat(outcome.getStatus()).isEqualTo("REVERSED");
        balances(u,p,"100","0");
        money("0","SELECT total_income FROM player_wallet WHERE player_id=?",p);
        money("40","SELECT amount FROM `transaction` WHERE related_order_id=? AND type='REWARD_REFUND'",o);
        money("-36","SELECT amount FROM `transaction` WHERE related_order_id=? AND type='REWARD_REVERSAL'",o);
        assertThat(count("SELECT COUNT(*) FROM `transaction` WHERE related_order_id=?",o)).isEqualTo(4);
        assertThat(count("SELECT COUNT(*) FROM operation_log WHERE module='reward-grab' AND target_id=?",r.getId())).isOne();
    }
}
