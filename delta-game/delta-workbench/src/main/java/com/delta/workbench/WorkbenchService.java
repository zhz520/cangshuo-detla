package com.delta.workbench;

import com.delta.workbench.WorkbenchSummary.WorkbenchCategory;
import com.delta.platform.PlatformRemote;
import com.delta.platform.PlatformService;
import com.delta.common.exception.BusinessException;
import com.delta.common.chat.util.ChatParticipantId;
import com.delta.common.security.service.StaffPermissions;
import com.delta.message.service.SystemNotificationService;
import com.delta.pay.service.PaymentService;
import com.delta.player.service.WithdrawDepositPolicy;
import com.delta.system.service.SysConfigService;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.workbench.UserAccountTodoQuery;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;

// 把可见且仍待处理的业务记录投影为工作台待办；已读与确认只记在接收者回执上，不推进原业务状态。
@Service
@RequiredArgsConstructor
public class WorkbenchService {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final Set<String> STAFF = Set.of("ADMIN", "CS");
    private final JdbcTemplate jdbc;
    private final StaffPermissions permissions;
    private final SystemNotificationService notices;
    private final PlatformService platform;
    private final PlatformRemote remote;
    private final SysConfigService config;
    private final PaymentService payments;
    private final com.delta.common.membership.CustomerMembershipQuery memberships;
    @Autowired(required = false)
    private TenantRegistry tenantRegistry;
    @Autowired(required = false)
    private UserAccountTodoQuery userAccountTodoQuery;
    private boolean mysql;

    @PostConstruct void configureCollation() {
        if (tenantRegistry != null && tenantRegistry.isSharedEnabled()) {
            mysql = true;
            return;
        }
        mysql = Boolean.TRUE.equals(jdbc.execute((ConnectionCallback<Boolean>) connection -> {
            String engine = connection.getMetaData().getDatabaseProductName();
            return "MySQL".equalsIgnoreCase(engine) || "MariaDB".equalsIgnoreCase(engine);
        }));
    }

    // Legacy business tables and new installations can use different utf8mb4 collations.
    // Normalize textual projections before UNION and before joining receipt keys.
    private String text(String expression) {
        return mysql ? "(CONVERT(" + expression + " USING utf8mb4) COLLATE utf8mb4_bin)" : expression;
    }

    public enum Filter { ALL, URGENT, UNREAD }
    record Scope(String type, long id, List<Kind> kinds, List<PlatformTask> platformTasks) {}
    record PlatformTask(Kind kind, String id, String version, String label, LocalDateTime time, boolean urgent) {}
    public record TaskRef(String kind, String id, String version) {}
    public record Task(String kind, String id, String version, String title, String reference, String state,
                       LocalDateTime since, boolean urgent, boolean unread, boolean acknowledged,
                       @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                       com.delta.common.membership.CustomerMembership.PlayerBadge customerMembership) {}
    private record TaskRow(Task task, Long customerId) {}
    public record TaskPage(List<Task> tasks, boolean hasMore) {}
    record Query(String sql, List<Object> args) {}

    // Approval assigns the order to the incoming player. A later ordinary assignment
    // writes ASSIGNED progress; an old relay must not label that new assignment.
    private static final class RelayAssignment {
        static final String MATCH = "EXISTS (SELECT 1 FROM order_relay_request rr WHERE rr.order_id=t.id "
                + "AND rr.new_player_id=t.player_id AND rr.status='APPROVED' AND rr.reviewed_at IS NOT NULL "
                + "AND NOT EXISTS (SELECT 1 FROM order_progress ap WHERE ap.order_id=t.id "
                + "AND ap.to_status='ASSIGNED' AND ap.created_at>rr.reviewed_at))";
    }

    // 集中定义各类待办的可见权限、待处理条件和加急阈值；适用的类型同时定义已办口径。
    enum Kind {
        ASSIGN("待指派订单", "order.manage", "`order` t", "t.id", "t.order_no", "t.status",
                "COALESCE((SELECT MAX(p.created_at) FROM order_progress p WHERE p.order_id=t.id AND p.to_status='PAID'),t.updated_at)", "t.status='PAID' AND t.player_id IS NULL", "30",
                "t.assign_time", "t.assign_time IS NOT NULL"),
        COMPLAINT("投诉与仲裁", "order.manage", "complaint t", "t.id", "NULL", "t.status",
                "t.updated_at", "t.status IN ('PENDING','PROCESSING','APPEALING')", "0",
                "t.updated_at", "t.status='RESOLVED'"),
        WITHDRAW("提现审核", "withdraw.review", "withdraw t", "t.id", "NULL", "t.status",
                "t.created_at", "t.status='PENDING'", "1440",
                "t.processed_at", "t.status IN ('COMPLETED','REJECTED')"),
        DEPOSIT_REFUND("押金退还审核", "withdraw.review", "player_deposit_refund t JOIN player p ON p.id=t.player_id",
                "t.id", "NULL", "t.status", "t.created_at", "t.status='PENDING'", "1440",
                "t.reviewed_at", "t.reviewed_at IS NOT NULL"),
        GRAB_RISK("抢单风控复核", "system.manage", "grab_risk_event t", "t.id", "NULL", "t.status",
                "t.occurred_at", "t.status='OPEN'", null, "t.reviewed_at", "t.status<>'OPEN'"),
        RELAY("接力申请", "order.manage", "order_relay_request t", "t.id", "NULL", "t.status",
                "t.updated_at", "t.status='PENDING'", "60", "t.reviewed_at", "t.status<>'PENDING'"),
        REPLACE("换人申请", "order.manage", "player_replace_request t", "t.id", "NULL", "t.status",
                "t.created_at", "t.status='PENDING'", "60", "t.processed_at", "t.status<>'PENDING'"),
        MATERIAL("主页素材审核", "media.review", "player_homepage_revision t", "t.id", "NULL", "t.status",
                "t.created_at", "t.status IN ('PENDING_REVIEW','PENDING_SYSTEM')", "1440", "t.reviewed_at", "t.status IN ('APPROVED','REJECTED')"),
        ENROLLMENT("打手入驻审核", "player.manage", "player t", "t.id", "NULL", "t.status",
                "t.created_at", "t.status='PENDING' AND t.deleted=0", "1440", null, null),
        IDENTITY("实名认证审核", "user.manage", "identity_verification t", "t.user_id", "NULL", "t.status",
                "t.submitted_at", "t.status='PENDING'", "1440", "t.reviewed_at", "t.status<>'PENDING'"),
        PRIVACY("隐私与注销申请", "user.manage", "privacy_request t", "t.id", "NULL", "t.status",
                "t.created_at", "t.status='PENDING'", "1440", "t.reviewed_at", "t.status<>'PENDING'"),
        REFUND("退款审批", "order.refund", "refund_request t JOIN `order` o ON o.id=t.order_id", "t.id",
                "o.order_no", "t.status", "t.submitted_at",
                "t.status IN ('REQUESTED','CS_REVIEWING','CS_REVIEWED','FAILED')", "240",
                "COALESCE(t.completed_at,t.admin_decided_at)", "t.status IN ('REFUNDED','ADMIN_REJECTED','REJECTED','CANCELLED')"),
        INVITE("待接受组队邀请", null, "order_player t JOIN `order` o ON o.id=t.order_id", "t.id",
                "t.order_id", "t.status", "t.created_at",
                "t.player_id=? AND t.status='INVITED' AND o.status IN ('ACCEPTED','WAITING_TEAMMATE','IN_PROGRESS') AND (t.invite_deadline IS NULL OR t.invite_deadline>CURRENT_TIMESTAMP)",
                "0", null, null),
        ACCEPT("待确认指派", null, "`order` t", "t.id", "NULL", "t.status",
                "COALESCE(t.assign_time,t.updated_at)", "t.player_id=? AND t.status='ASSIGNED' AND NOT " + RelayAssignment.MATCH, "15", null, null),
        RELAY_ACCEPT("待接力订单", null, "`order` t", "t.id", "NULL", "t.status",
                "COALESCE(t.assign_time,t.updated_at)", "t.player_id=? AND t.status='ASSIGNED' AND " + RelayAssignment.MATCH,
                "15", null, null),
        START("接单后尚未开始", null, "`order` t", "t.id", "NULL", "t.status",
                "COALESCE(t.accept_time,t.updated_at)",
                "t.player_id=? AND t.status='ACCEPTED' AND COALESCE(t.accept_time,t.updated_at)<=TIMESTAMPADD(MINUTE,-30,CURRENT_TIMESTAMP)",
                "0", null, null),
        PAY("待支付订单", null, "`order` t", "t.id", "NULL", "t.status", "t.created_at",
                "t.user_id=? AND t.status='PENDING_PAYMENT' AND (t.pay_deadline IS NULL OR t.pay_deadline>CURRENT_TIMESTAMP)",
                null, null, null),
        CONFIRM("待确认完成", null, "`order` t", "t.id", "NULL", "t.status", "COALESCE(t.complete_time,t.updated_at)",
                "t.user_id=? AND t.status='COMPLETED'", "720", null, null),
        SET_PASSWORD("设置登录密码", null),
        BIND_WECHAT_NOTICE("绑定微信通知", null),
        DEPOSIT("提现前补缴押金", null),
        CHAT("超时待回复会话", "chat.manage"),
        UPDATE("可更新正式版", "system.manage"),
        MAINTENANCE("维护期提醒", "system.manage");

        final String label, grant, table, id, reference, state, since, predicate, urgentAfter, doneAt, doneWhen;

        Kind(String label, String grant) {
            this(label, grant, null, null, null, null, null, null, null, null, null);
        }

        Kind(String label, String grant, String table, String id, String reference, String state, String since,
             String predicate, String urgentAfter, String doneAt, String doneWhen) {
            this.label = label;
            this.grant = grant;
            this.table = table;
            this.id = id;
            this.reference = reference;
            this.state = state;
            this.since = since;
            this.predicate = predicate;
            this.urgentAfter = urgentAfter;
            this.doneAt = doneAt;
            this.doneWhen = doneWhen;
        }
    }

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

    public WorkbenchSummary summary(Scope scope) {
        var query = joined(scope, "");
        var counts = new EnumMap<Kind, WorkbenchCategory>(Kind.class);
        jdbc.query("SELECT q.kind, COUNT(*) pending, SUM(q.urgent) urgent, SUM(CASE WHEN r.read_at IS NULL THEN 1 ELSE 0 END) unread "
                        + query.sql + " GROUP BY q.kind", rs -> {
            var kind = Kind.valueOf(rs.getString("kind"));
            counts.put(kind, new WorkbenchCategory(kind.name(), kind.label, rs.getLong("pending"), rs.getLong("urgent"), rs.getLong("unread")));
        }, query.args.toArray());
        var categories = scope.kinds.stream()
                .map(kind -> counts.getOrDefault(kind, new WorkbenchCategory(kind.name(), kind.label, 0, 0, 0))).toList();
        var chat = chatUnread(scope);
        return WorkbenchSummary.fromCategories(categories, handledToday(scope),
                notices.unreadCount(scope.type, scope.id), chat.messages(), chat.sessions());
    }

    private record UnreadChat(long messages, long sessions) {}

    private UnreadChat chatUnread(Scope scope) {
        boolean staff = STAFF.contains(scope.type);
        if (staff && !scope.kinds.contains(Kind.CHAT)) return new UnreadChat(0, 0);
        long participant = ChatParticipantId.encode(scope.type, scope.id);
        String senders = staff ? "'CS','ADMIN'" : "'"+scope.type+"'";
        String visible = staff ? "s.status='ACTIVE'" : """
                (s.status='ACTIVE' OR (s.status='CLOSED' AND s.rating IS NULL AND
                  (s.id1 BETWEEN 3000000000 AND 3999999999 OR s.id2 BETWEEN 3000000000 AND 3999999999)))
                """;
        return jdbc.queryForObject("""
            SELECT COUNT(*), COUNT(DISTINCT s.id) FROM chat_session s JOIN chat_message m ON m.session_id=s.id
            WHERE %s AND (s.id1=? OR s.id2=?)
              AND m.is_read=0 AND m.sender_type NOT IN (%s)
            """.formatted(visible, senders), (rs, row) -> new UnreadChat(rs.getLong(1), rs.getLong(2)), participant, participant);
    }

    private long handledToday(Scope scope) {
        var args = new ArrayList<Object>();
        var branches = scope.kinds.stream().filter(k -> k.doneAt != null)
                .map(k -> "SELECT COUNT(*) n FROM " + k.table + " WHERE " + k.doneWhen + " AND " + k.doneAt
                        + ">=CURRENT_DATE AND " + k.doneAt + "<TIMESTAMPADD(DAY,1,CURRENT_DATE)" + orderScope(scope, k, args, false)).toList();
        return branches.isEmpty() ? 0 : jdbc.queryForObject("SELECT SUM(n) FROM (" + String.join(" UNION ALL ", branches) + ") completed", Long.class, args.toArray());
    }

    // Complaint, relay and replacement pages use the CS queue even from the admin shell.
    private String orderScope(Scope scope, Kind kind, List<Object> args, boolean pending) {
        String predicate = switch (kind) {
            case COMPLAINT, RELAY, REPLACE -> " AND EXISTS (SELECT 1 FROM `order` owned WHERE owned.id=t.order_id AND (owned.cs_id=? OR owned.cs_id IS NULL))";
            case ASSIGN -> "CS".equals(scope.type) ? " AND (t.cs_id=? OR t.cs_id IS NULL)" : "";
            case REFUND -> !"CS".equals(scope.type) ? "" : pending
                    ? " AND (o.cs_id=? OR (o.cs_id IS NULL AND t.status IN ('REQUESTED','CS_REVIEWING')))"
                    : " AND o.cs_id=?";
            default -> "";
        };
        if (!predicate.isEmpty()) args.add(scope.id);
        return predicate;
    }

    public TaskPage tasks(Scope scope, String kind, Filter filter, int page, int size) {
        int limit = Math.max(1, Math.min(size, 50));
        int offset = (Math.max(1, Math.min(page, 10_000)) - 1) * limit;
        var query = joined(scope, kind);
        var args = new ArrayList<>(query.args);
        args.add(limit + 1);
        args.add(offset);
        String condition = switch (filter) {
            case ALL -> "";
            case URGENT -> " WHERE q.urgent=1";
            case UNREAD -> " WHERE r.read_at IS NULL";
        };
        var items = jdbc.query("SELECT q.*, r.read_at, r.acknowledged_at " + query.sql + condition
                        + " ORDER BY q.urgent DESC,q.since ASC,q.kind,q.task_id LIMIT ? OFFSET ?", (rs, i) -> {
            var taskKind = Kind.valueOf(rs.getString("kind"));
            var task = new Task(taskKind.name(), rs.getString("task_id"), rs.getString("task_version"),
                    taskKind.label, rs.getString("reference"), rs.getString("state"),
                    rs.getObject("since", LocalDateTime.class), rs.getInt("urgent") == 1,
                    rs.getTimestamp("read_at") == null, rs.getTimestamp("acknowledged_at") != null, null);
            return new TaskRow(task, rs.getObject("customer_id", Long.class));
        }, args.toArray());
        var visible = items.subList(0, Math.min(limit, items.size()));
        var tiers = memberships.find(visible.stream().map(TaskRow::customerId).toList());
        var tasks = visible.stream().map(row -> {
            Task t = row.task();
            var tier = tiers.get(row.customerId());
            return tier == null ? t : new Task(t.kind(), t.id(), t.version(), t.title(), t.reference(), t.state(),
                    t.since(), t.urgent(), t.unread(), t.acknowledged(), tier.forPlayer());
        }).toList();
        return new TaskPage(tasks, items.size() > limit);
    }

    // 仅对当前仍可见且版本匹配的待办写回执；重复确认保留首次确认时间。
    public void read(Scope scope, List<TaskRef> refs, boolean acknowledge) {
        if (refs == null || refs.isEmpty() || refs.size() > 50)
            throw new BusinessException(400, "请选择 1 到 50 项待办");
        for (var ref : refs) {
            if (ref == null || ref.kind == null || ref.id == null || ref.version == null
                    || ref.kind.length() > 32 || ref.id.length() > 64 || ref.version.length() > 96)
                throw new BusinessException(400, "待办参数无效");
        }
        var query = joined(scope, refs.size() == 1 ? refs.get(0).kind : "");
        var args = new ArrayList<>(query.args);
        var matches = new ArrayList<String>();
        for (var ref : refs) {
            matches.add("(q.kind=? AND q.task_id=? AND q.task_version=?)");
            Collections.addAll(args, ref.kind, ref.id, ref.version);
        }
        save(scope, query.sql + " WHERE " + String.join(" OR ", matches), args, acknowledge);
    }

    public void readAll(Scope scope) {
        var query = joined(scope, "");
        save(scope, query.sql + " WHERE r.read_at IS NULL", query.args, false);
    }

    private void save(Scope scope, String source, List<Object> args, boolean acknowledge) {
        var params = new ArrayList<Object>();
        Collections.addAll(params, scope.type, scope.id);
        params.addAll(args);
        jdbc.update("INSERT INTO workbench_receipt(receiver_type,receiver_id,task_kind,task_id,task_version,read_at,acknowledged_at) "
                + "SELECT ?,?,q.kind,q.task_id,q.task_version,CURRENT_TIMESTAMP,"
                + (acknowledge ? "CURRENT_TIMESTAMP " : "NULL ") + source
                + " ON DUPLICATE KEY UPDATE acknowledged_at=COALESCE(workbench_receipt.acknowledged_at,VALUES(acknowledged_at))",
                params.toArray());
    }

    // 汇总、列表与回执写入共用当前待办投影，避免写入超出查询范围的任务。
    private Query joined(Scope scope, String kind) {
        var branches = new ArrayList<String>();
        var args = new ArrayList<Object>();
        for (var k : scope.kinds) {
            if (k.table == null || !kind.isEmpty() && !kind.equals(k.name())) continue;
            String overdue = k.urgentAfter == null ? "0" : "CASE WHEN " + k.since
                    + "<=TIMESTAMPADD(MINUTE,-" + k.urgentAfter + ",CURRENT_TIMESTAMP) THEN 1 ELSE 0 END";
            // Acknowledging a task before it becomes urgent does not consume the later urgent reminder.
            String version = "CONCAT(" + k.state + ",':',COALESCE(" + k.since
                    + ",CAST('2000-01-01 00:00:00' AS DATETIME)),':'," + overdue + ")";
            String customer = "PLAYER".equals(scope.type) ? switch (k) {
                case INVITE -> "o.user_id";
                case ACCEPT, RELAY_ACCEPT, START -> "t.user_id";
                default -> "NULL";
            } : "NULL";
            branches.add("SELECT " + text("'" + k.name() + "'") + " kind, "
                    + text("CONCAT(''," + k.id + ")") + " task_id, " + text(version) + " task_version, "
                    + text("CONCAT(''," + k.reference + ")") + " reference, " + text(k.state) + " state, "
                    + k.since + " since, " + overdue + " urgent, " + customer + " customer_id FROM "
                    + k.table + " WHERE " + k.predicate + orderScope(scope, k, args, true));
            if (k.grant == null) args.add(scope.id);
        }
        if (scope.kinds.contains(Kind.CHAT) && (kind.isEmpty() || "CHAT".equals(kind))) {
            branches.add("SELECT " + text("'CHAT'") + " kind, " + text("CONCAT('',s.id)") + " task_id, "
                    + text("CONCAT('reply:',m.id)") + " task_version, NULL reference, " + text("'WAITING'")
                    + " state, m.created_at since, 1 urgent, NULL customer_id " + """
                FROM chat_session s JOIN chat_message m ON m.id=(
                    SELECT MAX(x.id) FROM chat_message x WHERE x.session_id=s.id)
                WHERE s.status='ACTIVE' AND (s.id1=? OR s.id2=?)
                  AND m.sender_type NOT IN ('CS','ADMIN')
                  AND m.created_at <= TIMESTAMPADD(MINUTE,-15,CURRENT_TIMESTAMP)
                """);
            long participant = ChatParticipantId.encodeCs(scope.id);
            Collections.addAll(args, participant, participant);
        }
        for (var task : scope.platformTasks) {
            if (!kind.isEmpty() && !kind.equals(task.kind.name())) continue;
            branches.add("SELECT " + text("CAST(? AS CHAR(32))") + " kind, " + text("CAST(? AS CHAR(64))")
                    + " task_id, " + text("CAST(? AS CHAR(96))") + " task_version, "
                    + text("CAST(? AS CHAR(128))") + " reference, " + text("'PENDING'") + " state, CAST(? AS DATETIME) since, "
                    + (task.urgent ? "1" : "0") + " urgent, NULL customer_id");
            Collections.addAll(args, task.kind.name(), task.id, task.version, task.label, task.time);
        }
        if (branches.isEmpty()) branches.add("SELECT '' kind,'' task_id,'' task_version,'' reference,'' state,CURRENT_TIMESTAMP since,0 urgent,NULL customer_id WHERE 1=0");
        Collections.addAll(args, scope.type, scope.id);
        return new Query(" FROM (" + String.join(" UNION ALL ", branches) + ") q LEFT JOIN workbench_receipt r ON "
                + "r.receiver_type=? AND r.receiver_id=? AND r.task_kind=q.kind AND r.task_id=q.task_id AND r.task_version=q.task_version", args);
    }
}
