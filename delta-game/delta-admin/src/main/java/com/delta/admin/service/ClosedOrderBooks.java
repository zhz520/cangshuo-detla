package com.delta.admin.service;

import com.delta.common.exception.BusinessException;
import com.delta.order.entity.Order;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.*;

/** Read-only proof for archiving a terminal order. Caller already holds the tenant's order row lock. */
@RequiredArgsConstructor
final class ClosedOrderBooks {
    private final JdbcTemplate jdbc;
    private record Payment(long id, String status, String kind, long owner, BigDecimal amount,
                           BigDecimal refunded, String refundNo, boolean completed, String method) {}
    private record Refund(long payment, long owner, String status, BigDecimal amount, boolean closed) {}
    private record Shares(BigDecimal amount, BigDecimal player, BigDecimal club, BigDecimal cs) {}

    void requireClosed(Order o) {
        long id = o.getId();
        boolean refunded = "REFUNDED".equals(o.getStatus());
        var payments = jdbc.query("""
                SELECT id,status,biz_type,user_id,amount,refund_amount,refund_no,refund_time,pay_method
                FROM payment WHERE order_id=? ORDER BY id FOR UPDATE
                """,(r,n)->new Payment(r.getLong(1),r.getString(2),r.getString(3),r.getLong(4),r.getBigDecimal(5),
                r.getBigDecimal(6),r.getString(7),r.getTimestamp(8)!=null,r.getString(9)),id);
        var requests = jdbc.query("""
                SELECT payment_id,user_id,status,amount,completed_at,active_order_id FROM refund_request
                WHERE order_id=? ORDER BY id FOR UPDATE
                """,(r,n)->new Refund(r.getLong(1),r.getLong(2),r.getString(3),r.getBigDecimal(4),
                r.getTimestamp(5)!=null && r.getObject(6)==null),id);
        Map<Long,BigDecimal> approved = new HashMap<>();
        for (Refund r : requests) {
            if (Set.of("REJECTED","ADMIN_REJECTED","CANCELLED").contains(r.status())) continue;
            if (!refunded || !"REFUNDED".equals(r.status()) || !r.closed() || r.owner()!=o.getUserId()
                    || r.amount().signum()<=0) reject(id,"退款尚未闭环");
            approved.merge(r.payment(),r.amount(),BigDecimal::add);
        }
        BigDecimal gross = BigDecimal.ZERO, returned = BigDecimal.ZERO;
        for (Payment p : payments) {
            if ("CLOSED".equals(p.status()) && p.refundNo()==null) continue;
            if (!"ORDER".equals(p.kind()) || p.owner()!=o.getUserId() || p.amount().signum()<=0)
                reject(id,"支付归属或金额不符");
            if (refunded) {
                if (!"REFUNDED".equals(p.status()) || !p.completed() || p.refundNo()==null || p.refunded()==null
                        || p.refunded().signum()<=0 || p.refunded().compareTo(p.amount())>0
                        || !same(p.refunded(),approved.remove(p.id()))) reject(id,"退款与支付未核平");
                returned = returned.add(p.refunded());
            } else if (!"PAID".equals(p.status()) || p.refundNo()!=null || p.refunded()!=null && p.refunded().signum()!=0)
                reject(id,"存在非终态支付或退款");
            if ("BALANCE".equals(p.method())) {
                if (!same(posted(id,p,"CONSUMPTION"),p.amount().negate())
                        || !same(posted(id,p,"REFUND"),refunded ? p.refunded() : BigDecimal.ZERO))
                    reject(id,"余额扣款或退款流水未核平");
            }
            gross = gross.add(p.amount());
        }
        if (!approved.isEmpty() || !same(gross,o.getAmount()) || gross.signum()<=0) reject(id,"订单实付不符");

        var ledgers = jdbc.query("SELECT amount,player_amount,club_amount,cs_amount FROM order_settlement_ledger WHERE order_id=? FOR UPDATE",
                (r,n)->new Shares(r.getBigDecimal(1),r.getBigDecimal(2),r.getBigDecimal(3),r.getBigDecimal(4)),id);
        var incomes = jdbc.queryForList("SELECT amount,reversed_amount,status FROM player_income_settlement WHERE order_id=? ORDER BY player_id FOR UPDATE",id);
        BigDecimal distributed = BigDecimal.ZERO;
        for (var income : incomes) {
            BigDecimal amount = (BigDecimal)income.get("amount");
            if (!"RELEASED".equals(income.get("status")) && !(refunded && "CANCELLED".equals(income.get("status"))
                    && same(amount,(BigDecimal)income.get("reversed_amount")))) reject(id,"仍有打手收益未结清");
            distributed = distributed.add(amount);
        }
        BigDecimal settlementRefund = jdbc.queryForObject("SELECT COALESCE(SUM(refund_amount),0) FROM order_settlement_refund WHERE order_id=?",BigDecimal.class,id);
        if (Integer.valueOf(1).equals(o.getSettled())) {
            if (ledgers.size()!=1 || o.getSettleTime()==null) reject(id,"缺少结算记录");
            Shares s = ledgers.get(0);
            if (!same(gross,s.amount()) || !same(gross,s.player().add(s.club()).add(s.cs()))
                    || !same(o.getSettleAmount(),distributed) || !same(s.player(),distributed)
                    || !same(returned,settlementRefund)) reject(id,"结算分成或退款未核平");
        } else if (!refunded || !Integer.valueOf(0).equals(o.getSettled()) || !ledgers.isEmpty()
                || !incomes.isEmpty() || o.getSettleTime()!=null || o.getSettleAmount()!=null || settlementRefund.signum()!=0)
            reject(id,"订单尚未完成结算");
        boolean pending = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM player_refund_recovery WHERE order_id=? AND remaining<>0)
                    OR EXISTS(SELECT 1 FROM player_reward WHERE order_id=? AND (pending_recovery<>0 OR status NOT IN ('PAID','REVERSED')))
                    OR EXISTS(SELECT 1 FROM invite_reward WHERE order_id=? AND status NOT IN ('PAID','CANCELLED','REVOKED'))
                    OR EXISTS(SELECT 1 FROM invite_reward_debt d JOIN invite_reward r ON r.id=d.reward_id
                              WHERE r.order_id=? AND d.status NOT IN ('RECOVERED','CANCELLED'))
                    OR EXISTS(SELECT 1 FROM complaint WHERE order_id=? AND status IN ('PENDING','PROCESSING','APPEALING'))
                """,Boolean.class,id,id,id,id,id));
        if (pending) reject(id,"仍有待追回款、待结算奖励或售后处理中");
    }

    private BigDecimal posted(long id, Payment p, String type) {
        return jdbc.queryForObject("""
                SELECT COALESCE(SUM(amount),0) FROM `transaction` WHERE related_order_id=? AND related_payment_id=?
                    AND user_type='USER' AND user_id=? AND type=?
                """,BigDecimal.class,id,p.id(),p.owner(),type);
    }

    private static boolean same(BigDecimal a, BigDecimal b) { return a!=null && b!=null && a.compareTo(b)==0; }
    private static void reject(long id, String reason) { throw new BusinessException(409,"订单 #"+id+"："+reason); }
}
