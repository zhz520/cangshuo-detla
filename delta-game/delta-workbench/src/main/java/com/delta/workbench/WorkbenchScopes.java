package com.delta.workbench;

import com.delta.common.exception.BusinessException;
import com.delta.common.workbench.UserAccountTodoQuery;
import com.delta.common.security.service.StaffPermissions;
import com.delta.player.service.WithdrawDepositPolicy;
import com.delta.pay.service.PaymentService;
import com.delta.platform.PlatformRemote;
import com.delta.platform.PlatformService;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import static com.delta.workbench.WorkbenchService.*;

@Component
@RequiredArgsConstructor
class WorkbenchScopes {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Set<String> STAFF = Set.of("ADMIN", "CS");
    private final JdbcTemplate jdbc;
    private final StaffPermissions permissions;
    private final PlatformService platform;
    private final PlatformRemote remote;
    private final SysConfigService config;
    private final PaymentService payments;
    @Autowired(required = false)
    private UserAccountTodoQuery userAccountTodoQuery;

    // 打手和客户按本人业务生成待办；员工按当前权限与授权功能裁剪，演示账号不进入业务待办。
    Scope scope(String type, long id, String domain) {
        if ("PLAYER".equals(type)) {
            var deposit = WithdrawDepositPolicy.evaluate(id, jdbc, config, payments);
            var tasks = new ArrayList<PlatformTask>();
            if (deposit.needsPayment() && jdbc.queryForObject("""
                    SELECT COUNT(*) FROM player_wallet w JOIN player p ON p.id=w.player_id
                    WHERE w.player_id=? AND w.balance>0 AND p.status='ACTIVE' AND p.deleted=0
                    """, Long.class, id) > 0) {
                String amount = deposit.outstandingAmount().stripTrailingZeros().toPlainString();
                tasks.add(new PlatformTask(Kind.DEPOSIT, "deposit", amount,
                        "需补缴 ¥" + amount, LocalDate.now(ZONE).atStartOfDay(), false));
            }
            return new Scope(type, id, List.of(Kind.INVITE, Kind.ACCEPT, Kind.RELAY_ACCEPT, Kind.START, Kind.DEPOSIT), List.copyOf(tasks));
        }
        if ("USER".equals(type)) {
            var tasks = new ArrayList<PlatformTask>();
            if (userAccountTodoQuery != null) {
                var status = userAccountTodoQuery.evaluate(id);
                if (status != null) {
                    var today = LocalDate.now(ZONE).atStartOfDay();
                    if (status.needsPassword()) {
                        tasks.add(new PlatformTask(Kind.SET_PASSWORD, "password", "unset",
                                "设置密码后可使用手机号和密码登录", today, false));
                    }
                    if (status.needsWechatNotice()) {
                        tasks.add(new PlatformTask(Kind.BIND_WECHAT_NOTICE, "wechat-notice", "unbound",
                                "绑定公众号及时接收订单进度与消息通知", today, false));
                    }
                }
            }
            return new Scope(type, id, List.of(Kind.PAY, Kind.CONFIRM, Kind.SET_PASSWORD, Kind.BIND_WECHAT_NOTICE), List.copyOf(tasks));
        }
        if (!STAFF.contains(type)) throw new BusinessException(403, "当前账号无法访问待办");
        boolean admin = "ADMIN".equals(type);
        Set<String> granted = new HashSet<>(permissions.forStaff(id, type));
        if (granted.contains("demo.read")) throw new BusinessException(403, "演示账号不可查看业务待办");
        var kinds = new ArrayList<Kind>();
        var platformTasks = new ArrayList<PlatformTask>();
        for (Kind kind : Kind.values()) {
            if (kind.grant == null || !can(granted, kind.grant)) continue;
            if (kind == Kind.ASSIGN && !can(granted, "order.read")) continue;
            if (kind == Kind.IDENTITY && (!admin || !platform.featureEnabled("identity_verification", domain))) continue;
            if (!admin && EnumSet.of(Kind.WITHDRAW, Kind.GRAB_RISK, Kind.PRIVACY, Kind.UPDATE, Kind.MAINTENANCE).contains(kind)) continue;
            kinds.add(kind);
        }
        if (kinds.contains(Kind.UPDATE)) {
            var release = remote.pendingReleaseVersion();
            if (release != null) platformTasks.add(new PlatformTask(Kind.UPDATE, "release", release,
                    release, LocalDate.now(ZONE).atStartOfDay(), false));
            var project = remote.project();
            try {
                String end = project == null ? "" : project.path("maintenanceUntil").asText();
                var overview = end.isBlank() ? platform.overview() : null;
                Instant until = end.isBlank() ? (overview == null ? null : overview.expiresAt()) : Instant.parse(end);
                if (until != null) {
                    var date = until.atZone(ZONE).toLocalDateTime();
                    long days = ChronoUnit.DAYS.between(LocalDate.now(ZONE), date.toLocalDate());
                    if (days <= 30) {
                        String phase = until.isBefore(Instant.now()) ? "expired" : days <= 1 ? "1" : days <= 7 ? "7" : "30";
                        platformTasks.add(new PlatformTask(Kind.MAINTENANCE, "maintenance", until + ":" + phase,
                                until.isBefore(Instant.now()) ? "维护期已结束" : "维护期至 " + date.toLocalDate(), date, days <= 7));
                    }
                }
            } catch (java.time.DateTimeException ignored) { /* Ignore an unavailable maintenance date. */ }
        }
        return new Scope(type, id, List.copyOf(kinds), List.copyOf(platformTasks));
    }

    // 普通通配权限不能替代退款审批的显式授权。
    private boolean can(Set<String> granted, String code) {
        return granted.contains(code) || (!"order.refund".equals(code) && granted.contains("*"));
    }

}
