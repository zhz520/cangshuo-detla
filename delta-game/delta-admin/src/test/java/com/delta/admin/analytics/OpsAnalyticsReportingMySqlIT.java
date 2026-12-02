package com.delta.admin.analytics;

import com.delta.reporting.ops.OpsAnalyticsController;
import com.delta.reporting.ops.OpsAnalyticsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Explicit -Dtest only. Real migrated schema, assigned reporting IDs and time window.
 * Each case rolls back all synthetic rows even if it fails. No payment/refund APIs are called. */
class OpsAnalyticsReportingMySqlIT {
    private static final LocalDate DAY = LocalDate.of(2031,3,2);
    private static final String D = "2031-03-02 ", BEFORE = "2031-03-01 22:00:00", AFTER = "2031-03-03 00:00:00";
    private static final long BASE = 1_350_710_000L;
    private JdbcTemplate db;
    private TransactionTemplate tx;
    private OpsAnalyticsController api;

    @BeforeEach void setup() {
        var ds = OpsAnalyticsFixture.dataSource();
        db = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        api = new OpsAnalyticsController(new OpsAnalyticsService(db));
    }

    private void fixture(Runnable test) {
        tx.executeWithoutResult(status -> {status.setRollbackOnly(); test.run();});
    }

    private long id(int n) { return BASE+n; }
    private void user(int n,String since,boolean guest) {
        db.update("INSERT INTO `user`(id,openid,nickname,created_at,is_guest) VALUES(?,?,?,?,?)",
                id(n),"ops-report-"+n,"买家隐私"+n,since,guest);
    }
    private void order(int n,int user,int product,String state,String time,Integer coupon) {
        db.update("""
                INSERT INTO `order`(id,order_no,user_id,product_id,product_name,amount,status,game_account,
                             coupon_id,coupon_name,coupon_discount_amount,member_discount_amount,created_at)
                VALUES(?,?,?,?,?,100,?,'fixture',?,?,?,5,?)
                """,id(n),"OR"+id(n),id(user),id(product),"商品"+product,state,
                coupon==null ? null : id(coupon),coupon==null ? null : "测试券",coupon==null ? 0 : 10,time);
    }
    private void payment(int n,int order,int user,String state,String paid,String refundTime,int refund) {
        db.update("""
                INSERT INTO payment(id,payment_no,order_id,user_id,biz_type,amount,pay_method,status,paid_at,refund_time,refund_amount)
                VALUES(?,?,?,?,'ORDER',100,'BALANCE',?,?,?,?)
                """,id(n),"PR"+id(n),id(order),id(user),state,paid,refundTime,refund);
    }
    private void claim(int n,int template,int user,String claimed,Integer usedOrder) {
        db.update("""
                INSERT INTO user_coupon(id,template_id,user_id,status,claimed_at,expires_at,used_order_id)
                VALUES(?,?,?,?,?,'2031-04-01',?)
                """,id(n),id(template),id(user),usedOrder==null ? "AVAILABLE":"USED",claimed,usedOrder==null ? null : id(usedOrder));
    }
    private void template(int n) {
        db.update("""
                INSERT INTO coupon_template(id,name,type,coupon_value,min_spend,valid_days,total)
                VALUES(?,'规则测试券','AMOUNT',10,1,90,100)
                """,id(n));
    }
    private void request(int n,int order,int user,String state,String submit,String finish,int amount,String reason) {
        db.update("""
                INSERT INTO refund_request(id,refund_no,order_id,order_no,user_id,amount,reason,status,order_status_before,
                            requester_type,requester_id,submitted_at,completed_at,source_type)
                VALUES(?,?,?,?,?,?,?,?,'PAID','USER',?,?,?,'CUSTOMER')
                """,id(n),"RR"+id(n),id(order),"OR"+id(order),id(user),amount,reason,state,id(user),submit,finish);
    }

    @SuppressWarnings("unchecked")
    private Map<String,Object> summary(Map<String,Object> data) {return (Map<String,Object>)data.get("summary");}
    @SuppressWarnings("unchecked")
    private List<Map<String,Object>> rows(Map<String,Object> data,String key) {return (List<Map<String,Object>>)data.get(key);}
    private void number(Map<String,Object> row,String key,String expected) {
        assertThat(new BigDecimal(row.get(key).toString())).as(key).isEqualByComparingTo(expected);
    }

    @Test void historicalFirstRepeatMedianPartialRefundAndStablePagination() {
        fixture(() -> {
            user(1,D+"00:00:00",false); user(2,BEFORE,false); user(3,D+"01:00:00",false);
            user(4,D+"00:00:00",true); user(5,D+"23:59:59",false); user(6,AFTER,false);
            order(11,1,400,"CANCELLED",D+"01:00:00",null);
            order(12,1,400,"REFUNDED",D+"01:30:00",null);
            payment(42,12,1,"REFUNDED",D+"01:30:00",D+"02:00:00",100);
            order(13,1,401,"REFUNDED",D+"04:00:00",null);
            payment(43,13,1,"REFUNDED",D+"04:00:00",D+"07:00:00",20);
            order(14,1,402,"PAID",D+"05:00:00",null); // older paid order without a payment row
            order(15,2,400,"CONFIRMED",BEFORE,null);
            order(16,2,400,"REFUNDING",D+"03:00:00",null);
            payment(46,16,2,"REFUNDING",D+"03:00:00",null,100); // not posted
            order(17,3,403,"PAID",D+"04:00:00",null);
            order(18,4,400,"PAID",D+"05:00:00",null); order(19,6,400,"PAID",AFTER,null);
            var report=api.customers(DAY,DAY,1,1,"day").getData(); var s=summary(report);
            number(s,"registeredUsers","3"); number(s,"firstOrderUsers","2"); number(s,"buyers","3");
            number(s,"repeatUsers","2"); number(s,"repeatRate","66.67"); number(s,"conversionRate","66.67");
            number(s,"avgHours","3.5"); number(s,"medianHours","3.5"); number(report,"total","2");
            assertThat(rows(report,"records").get(0)).containsEntry("firstProduct","商品403").containsEntry("maskedNickname","买**");
            assertThat(rows(report,"trend")).hasSize(1); number(rows(report,"trend").get(0),"firstOrderUsers","2");
            number(rows(report,"distribution").get(0),"users","2"); number(rows(report,"distribution").get(1),"users","1");
            var other=api.customers(DAY,DAY,2,1,"week").getData();
            var first=rows(other,"records").get(0);
            number(first,"firstAmount","80"); number(first,"effectiveOrders","2");
            assertThat(first).containsEntry("firstProduct","商品401").containsEntry("registeredAt","2031-03-02T00:00:00");
            assertThat(rows(other,"trend").get(0).get("date").toString()).isEqualTo("2031-02-24");
            assertThat(report.toString()).doesNotContain("买家隐私");
        });
    }

    @Test void couponFlowsIncludePriorClaimsPriorSalesReissueAndCrossPeriodReversal() {
        fixture(() -> {
            user(1,BEFORE,false);template(100);template(101);
            // Same coupon: previous month's paid order is reversed today; today it is used again.
            claim(110,100,1,"2031-02-23",22);
            claim(111,100,1,D+"00:00:00",23);claim(112,100,1,D+"23:59:59",null);
            claim(113,101,1,D+"01:00:00",24);
            order(21,1,400,"REFUNDED","2031-02-28",110);
            payment(51,21,1,"REFUNDED","2031-02-28",D+"00:00:00",100);
            order(22,1,402,"PAID",D+"10:00:00",110);
            payment(52,22,1,"PAID",D+"10:00:00",null,0);
            // A late second WeChat payment is reversed by the channel, not a return of the business order.
            payment(55,22,1,"REFUNDED",D+"10:15:00",D+"10:20:00",100);
            db.update("UPDATE payment SET refund_reason='迟到或重复支付自动原路退款' WHERE id=?",id(55));
            order(23,1,402,"REFUNDED",D+"11:00:00",111);
            payment(53,23,1,"REFUNDED",D+"11:00:00",D+"12:00:00",30);
            order(24,1,401,"PAID",D+"09:00:00",113);
            var report=api.coupons(DAY,DAY,1,2,id(100)).getData(); var s=summary(report);
            number(s,"claimed","2");number(s,"redeemed","2");number(s,"cohortRedeemed","1");
            number(s,"redemptionRate","50");number(s,"buyers","1");number(s,"recovered","1");
            number(s,"netDiscount","10");number(s,"turnover","70");number(report,"total","3");
            number(rows(report,"ranking").get(0),"netDiscount","10");
            var partial=rows(report,"records").get(0);
            assertThat(partial).containsEntry("recovered",false).containsEntry("paidInPeriod",true).containsEntry("refundedInPeriod",true);
            number(partial,"netDiscount","10");number(partial,"originalAmount","115");
            var reversal=rows(api.coupons(DAY,DAY,2,2,id(100)).getData(),"records").get(0);
            assertThat(reversal).containsEntry("orderNo","OR"+id(21)).containsEntry("recovered",true)
                    .containsEntry("paidInPeriod",false).containsEntry("refundedInPeriod",true);
            number(reversal,"netDiscount","-10");
            var previous=api.coupons(LocalDate.of(2031,2,28),LocalDate.of(2031,2,28),1,10,id(100)).getData();
            number(summary(previous),"netDiscount","10");number(summary(previous),"claimed","0");
            assertThat(summary(previous).get("redemptionRate")).isNull();
            number(summary(api.coupons(DAY,DAY,1,20,null).getData()),"redeemed","3");
        });
    }

    @Test void legacyFullRefundWithoutDateNeverCreatesPositiveBenefitOrDatedRecovery() {
        fixture(() -> {
            user(1,BEFORE,false);template(100);
            claim(110,100,1,BEFORE,null);claim(111,100,1,BEFORE,null);
            order(21,1,400,"REFUNDED",D+"01:00:00",110);
            payment(51,21,1,"REFUNDED",D+"01:00:00",null,100);
            order(22,1,400,"REFUNDED",D+"02:00:00",111); // only terminal order state survived
            var report=api.coupons(DAY,DAY,1,10,id(100)).getData();
            number(summary(report),"redeemed","2");number(summary(report),"recovered","0");
            number(summary(report),"netDiscount","0");number(summary(report),"turnover","0");
            assertThat(rows(report,"records")).hasSize(2).allSatisfy(row -> {
                number(row,"netDiscount","0");
                assertThat(row).containsEntry("refundTimeUnknown",true)
                        .containsEntry("recovered",null).containsEntry("refundedInPeriod",null);
            });
            number(rows(report,"ranking").get(0),"netDiscount","0");
        });
    }

    @Test void refundsUseTwoEventClocksDoNotLeakFreeTextAndKeepStableRankTies() {
        fixture(() -> {
            user(1,BEFORE,false);user(2,BEFORE,false);
            order(31,1,402,"REFUNDED",BEFORE,null);
            order(32,2,401,"REFUNDED",D+"03:00:00",null);
            order(33,2,401,"CONFIRMED",D+"04:00:00",null);
            order(34,1,403,"CANCELLED",D+"05:00:00",null);
            request(61,31,1,"REFUNDED",BEFORE,D+"00:00:00",100,"其他 仅供夹具核对的隐私文字");
            request(62,32,2,"REFUNDED",D+"04:00:00",D+"23:59:59",100,"未接单");
            request(63,33,2,"ADMIN_REJECTED",D+"04:00:00",null,100,"重复下单");
            request(64,33,2,"REQUESTED",AFTER,null,100,"不同意");
            var report=api.refunds(DAY,DAY,1,1,"rate").getData();var s=summary(report);
            number(s,"requests","2");number(s,"refunded","2");number(s,"refundAmount","200");number(s,"paidOrders","2");
            number(s,"refundRate","100");number(report,"total","2");
            var products=rows(report,"ranking");
            number(products.get(0),"productId",String.valueOf(id(401)));number(products.get(0),"refundRate","50");
            assertThat(products.get(1).get("refundRate")).isNull();
            var ignored=rows(report,"distribution").stream().filter(r->"其他".equals(r.get("reason"))).findFirst().orElseThrow();
            number(ignored,"requests","0");number(ignored,"refundAmount","100");number(ignored,"share","0");
            assertThat(rows(report,"records").get(0).get("refundRate")).isNull();
            number(rows(api.refunds(DAY,DAY,2,1,"count").getData(),"records").get(0),"refundRate","50");
            assertThat(report.toString()).doesNotContain("仅供夹具核对的隐私文字","买家隐私","user_id","openid");
        });
    }
}
