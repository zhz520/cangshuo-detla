package com.delta.player.service;

import com.delta.order.service.OrderTeamShares;
import com.delta.common.order.OrderLifecycleGuard;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.chat.service.ChatSessionService;
import com.delta.common.chat.util.ChatParticipantId;
import com.delta.common.customer.CsRoutingService;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.utils.Money;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.order.service.OrderAssignmentRules;
import com.delta.order.service.OrderPlayerService;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import com.delta.player.entity.Player;
import com.delta.system.service.SysConfigService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/** 负责协同队伍的邀请、换人、分成和主手变更；写操作以当前订单和成员状态为准。 */
@Service
@RequiredArgsConstructor
public class OrderTeamService {
    private static final Set<String> OPEN = Set.of("ACCEPTED", "WAITING_TEAMMATE", "IN_PROGRESS");
    private static final Set<String> SPLITS = Set.of("FIFTY_FIFTY", "FORTY_SIXTY", "THIRTY_SEVENTY", "CUSTOM");

    private final OrderService orders;
    private final OrderPlayerService members;
    private final OrderProgressService progress;
    private final PlayerService players;
    private final PlayerLevelService levels;
    private final ChatSessionService chats;
    private final ApplicationEventPublisher events;
    private final SysConfigService config;
    private final CrossModuleMapper identities;
    private final CsRoutingService csRouting;
    private final JdbcTemplate jdbc;

    public record Actor(String type, Long id) {}
    public record Invite(Long inviteePlayerId, Long replacedTeammateId, Long replacedMemberId, String splitType, BigDecimal customAmount, String reason) {}
    public record Primary(Long playerId, Long expectedPrimaryId, String reason) {}
    public record Decision(Long memberId) {}
    public record Reason(String reason) {}
    public record Candidate(Long id, String nickname, String avatar, BigDecimal avgRating, Integer completedOrders,
                            Integer activeOrders, Integer levelId, String levelName) {}
    public record Candidates(Page<Candidate> players, int maxConcurrent, Integer requiredLevelId, String requiredLevelName) {}

    public List<OrderPlayer> roster(Long orderId) {
        LocalDateTime now = LocalDateTime.now();
        var result = members.list(rows(orderId).orderByDesc(OrderPlayer::getId));
        for (var member : result) {
            member.setNickname(identities.selectPlayerNickname(member.getPlayerId()));
            member.setAvatar(identities.selectPlayerAvatar(member.getPlayerId()));
            if ("INVITED".equals(member.getStatus()) && expired(member, now)) member.setStatus("EXPIRED");
        }
        return result;
    }

    public Candidates candidates(Long orderId, Actor actor, long page, long size, String keyword) {
        return candidates(orderId, actor, page, size, keyword, false);
    }

    public Candidates candidates(Long orderId, Actor actor, long page, long size, String keyword, boolean primary) {
        Order order = requireOrder(orderId);
        authorize(order, actor, false);
        if (primary) { requireStaff(actor); requirePrimaryOpen(order); }
        else { requireOpen(order); requireCooperation(); }
        if (keyword != null && keyword.length() > 50) throw new BusinessException(400, "搜索内容过长");
        var used = activePlayers(orderId, LocalDateTime.now()).stream().map(OrderPlayer::getPlayerId).toList();
        var filter = new LambdaQueryWrapper<Player>().eq(Player::getStatus, "ACTIVE").eq(Player::getIsOnline, 1)
                .select(Player::getId, Player::getNickname, Player::getAvatar, Player::getAvgRating, Player::getLevel)
                .ne(order.getPlayerId()!=null, Player::getId, order.getPlayerId()).notIn(!used.isEmpty(), Player::getId, used)
                .like(keyword != null && !keyword.isBlank(), Player::getNickname, keyword)
                .orderByDesc(Player::getAvgRating).orderByAsc(Player::getId);
        boolean staff = isStaff(actor.type());
        if (staff) OrderAssignmentRules.restrictToRequestedLevel(order, filter, Player::getLevel);
        var result = players.page(new Page<Player>(Math.max(1, page), Math.max(1, Math.min(50, size))), filter);
        var out = TeamCandidateProjection.page(result, staff, levels, identities);
        Integer requiredLevelId = staff ? order.getRequestedPlayerLevelId() : null;
        return new Candidates(out, maxConcurrent(), requiredLevelId, requiredLevelId == null ? null : order.getPlayerLevelName());
    }

    /** 创建待接受的协同名额；邀请对象和替换对象都要在当前订单上下文中校验。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void invite(Long orderId, Actor actor, Invite request) {
        addMember(orderId, actor, request, false);
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void directMember(Long orderId, Actor actor, Invite request) {
        requireStaff(actor);
        addMember(orderId, actor, request, true);
    }

    private void addMember(Long orderId, Actor actor, Invite request, boolean direct) {
        Order order = requireOrder(orderId);
        authorize(order, actor, true);
        requireOpen(order);
        requireMutableTeam(orderId);
        requireCooperation();
        if (request == null || request.inviteePlayerId() == null || request.inviteePlayerId().equals(order.getPlayerId()))
            throw new BusinessException(400, "请选择其他可用打手");
        if (request.splitType() == null || !SPLITS.contains(request.splitType()))
            throw new BusinessException(400, "请选择有效的分成方式");
        String reason = reason(request.reason(), request.replacedTeammateId() != null && !"PLAYER".equals(actor.type()));
        BigDecimal customAmount = "CUSTOM".equals(request.splitType()) ? Money.positive(request.customAmount()) : null;
        LocalDateTime now = LocalDateTime.now();
        members.update(new LambdaUpdateWrapper<OrderPlayer>().eq(OrderPlayer::getOrderId, orderId)
                .eq(OrderPlayer::getRole, "TEAMMATE").eq(OrderPlayer::getStatus, "INVITED")
                .le(OrderPlayer::getInviteDeadline, now).set(OrderPlayer::getStatus, "EXPIRED")
                .set(OrderPlayer::getRejectedAt, now));
        List<OrderPlayer> active = activeMembers(orderId, now);
        OrderPlayer outgoing = request.replacedTeammateId() == null ? null : active.stream()
                .filter(m -> "TEAMMATE".equals(m.getRole()) && request.replacedTeammateId().equals(m.getPlayerId())
                        && "ACCEPTED".equals(m.getStatus()))
                .findFirst().orElseThrow(() -> new BusinessException(409, "原队友已不在队伍中，请刷新订单"));
        if (request.replacedMemberId()!=null && (outgoing==null || !request.replacedMemberId().equals(outgoing.getId())))
            throw new BusinessException(409, "原队友记录已变化，请刷新订单");
        if (outgoing != null && active.stream().anyMatch(m -> "INVITED".equals(m.getStatus())
                && outgoing.getId().equals(m.getReplacesParticipantId()))) {
            throw new BusinessException(409, "这位队友已有待接受的更换邀请");
        }
        if (outgoing == null && active.stream().filter(m -> "TEAMMATE".equals(m.getRole())
                && ("ACCEPTED".equals(m.getStatus()) || m.getReplacesParticipantId() == null)).count() >= capacity(order))
            throw new BusinessException(409, "当前订单队伍人数已满");
        if (active.stream().anyMatch(m -> request.inviteePlayerId().equals(m.getPlayerId())))
            throw new BusinessException(409, "该打手已在队或已有待处理邀请");
        if (identities.lockActivePlayer(request.inviteePlayerId()) == null)
            throw new BusinessException(409, "新队友不在线或不可接单");
        if (isStaff(actor.type()))
            OrderAssignmentRules.requireRequestedLevel(order, () -> identities.selectPlayerLevelForUpdate(request.inviteePlayerId()));
        if (identities.countActivePlayerOrders(request.inviteePlayerId()) >= maxConcurrent())
            throw new BusinessException(409, "该打手进行中的订单已达上限");

        OrderPlayer invitation = new OrderPlayer();
        invitation.setOrderId(orderId);
        invitation.setPlayerId(request.inviteePlayerId());
        invitation.setRole("TEAMMATE");
        invitation.setStatus(direct ? "ACCEPTED" : "INVITED");
        invitation.setInvitedBy(actor.id());
        invitation.setInvitedByType(actor.type());
        invitation.setReplacesParticipantId(outgoing == null ? null : outgoing.getId());
        invitation.setSplitType(request.splitType());
        invitation.setSplitAmount(customAmount);
        invitation.setInvitedAt(now);
        if (direct) invitation.setAcceptedAt(now);
        else invitation.setInviteDeadline(now.plusMinutes(5));
        invitation.setCreatedAt(now);
        if (direct && outgoing != null) {
            changeStatus(members, outgoing, "REPLACED", now);
            active.remove(outgoing);
        }
        active.add(invitation);
        OrderTeamShares.validateNewShares(order, active, config);
        if (!members.save(invitation)) throw new BusinessException(409, "邀请未保存，请重试");
        String prior = order.getStatus();
        updateReadiness(order, active, now);
        String name = journal().displayName(invitation.getPlayerId());
        if (direct) {
            journal().directChange(order, actor, invitation, outgoing, reason);
            chats.findOrCreate(ChatParticipantId.encodePlayer(order.getPlayerId()), ChatParticipantId.encodePlayer(invitation.getPlayerId()));
            if ("WAITING_TEAMMATE".equals(prior) && "ACCEPTED".equals(order.getStatus()))
                journal().notice("TEAM_READY", "USER", order.getUserId(), orderId, "打手已组队完成");
            return;
        }
        if (outgoing == null) {
            journal().log(orderId, actor, "TEAMMATE_INVITED", "邀请队友 " + name, reason);
        } else {
            journal().log(orderId, actor, "TEAMMATE_REPLACE_INVITED",
                    "邀请 " + name + " 接替 " + journal().displayName(outgoing.getPlayerId()) + "，等待新队友接受", reason);
        }
        journal().notice("TEAMMATE_INVITED", "PLAYER", invitation.getPlayerId(), orderId,
                outgoing == null ? "您收到一份组队邀请，请尽快确认" : "您收到一份协同接替邀请，请确认分成后接受");
        if (!"PLAYER".equals(actor.type())) journal().notice("TEAMMATE_INVITED_STAFF", "PLAYER", order.getPlayerId(), orderId,
                "后台已向 " + name + " 发出协同邀请");
    }

    /** 只接受目标打手本人仍有效的待处理邀请；事务内锁定并复核履约及账号状态。 */
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void accept(Long orderId, Long playerId, Long memberId) {
        Order order = requireOrder(orderId);
        requireOpen(order);
        requireMutableTeam(orderId);
        LocalDateTime now = LocalDateTime.now();
        OrderPlayer invite = pending(orderId, playerId, memberId, now);
        if (identities.lockActivePlayer(playerId) == null)
            throw new BusinessException(403, "打手未上班、未通过审核或账号已冻结，无法接单");
        if (isStaff(invite.getInvitedByType()))
            OrderAssignmentRules.requireRequestedLevel(order, () -> identities.selectPlayerLevelForUpdate(playerId));
        int max = maxConcurrent();
        if (identities.countActivePlayerOrders(playerId) >= max)
            throw new BusinessException(400, "您当前进行中的订单已达上限(" + max + "单)");
        now = LocalDateTime.now();
        if (expired(invite, now)) throw new BusinessException(409, "邀请已过期");
        var active = activeMembers(orderId, now);
        var outgoing = invite.getReplacesParticipantId() == null ? null : active.stream()
                .filter(m -> "TEAMMATE".equals(m.getRole()) && invite.getReplacesParticipantId().equals(m.getId())
                        && "ACCEPTED".equals(m.getStatus()))
                .findFirst().orElseThrow(() -> new BusinessException(409, "原队友已变更，此邀请无法接受"));
        long count = acceptedCount(active) - (outgoing == null ? 0 : 1);
        if (count >= capacity(order) || playerId.equals(order.getPlayerId()))
            throw new BusinessException(409, "订单队伍已变化，无法接受邀请");
        active.removeIf(m -> Objects.equals(m.getId(), invite.getId()) || (outgoing != null && outgoing.getId().equals(m.getId())));
        String prior = order.getStatus();
        if (outgoing != null) changeStatus(members, outgoing, "REPLACED", now);
        changeStatus(members, invite, "ACCEPTED", now);
        active.add(invite);
        OrderTeamShares.validateShares(order, active, config);
        updateReadiness(order, active, now);
        Actor actor = new Actor("PLAYER", playerId);
        if (outgoing != null) {
            journal().log(orderId, actor, "TEAMMATE_REPLACED", journal().displayName(playerId) + " 已接受邀请并接替 " + journal().displayName(outgoing.getPlayerId()), "");
            journal().notice("TEAMMATE_REMOVED", "PLAYER", outgoing.getPlayerId(), orderId, "新队友已接受邀请，您已退出本单协作");
        } else {
            journal().log(orderId, actor, "TEAMMATE_ACCEPTED", "队友确认分成方案并接受邀请", "");
        }
        chats.findOrCreate(ChatParticipantId.encodePlayer(order.getPlayerId()), ChatParticipantId.encodePlayer(playerId));
        journal().notice("TEAMMATE_ACCEPTED", "PLAYER", order.getPlayerId(), orderId,
                outgoing != null ? "新队友已接受邀请，协同换人完成" : "队友已接受协同邀请");
        notifyInvitingStaff(invite, order, "TEAMMATE_ACCEPTED", "新队友已接受协同邀请");
        if ("WAITING_TEAMMATE".equals(prior) && "ACCEPTED".equals(order.getStatus()))
            journal().notice("TEAM_READY", "USER", order.getUserId(), orderId, "打手已组队完成");
    }

    @Transactional(rollbackFor = Exception.class)
    public void reject(Long orderId, Long playerId, Long memberId) {
        Order order = requireOrder(orderId);
        requireOpen(order);
        requireMutableTeam(orderId);
        LocalDateTime now = LocalDateTime.now();
        OrderPlayer invite = pending(orderId, playerId, memberId, now);
        changeStatus(members, invite, "REJECTED", now);
        journal().log(orderId, new Actor("PLAYER", playerId), "TEAMMATE_REJECTED",
                invite.getReplacesParticipantId() == null ? "队友拒绝邀请" : "新队友拒绝更换邀请，原队友保留", "");
        journal().notice("TEAMMATE_REJECTED", "PLAYER", order.getPlayerId(), orderId,
                invite.getReplacesParticipantId() == null ? "队友已拒绝邀请" : "新队友已拒绝更换邀请，原队友仍在队伍中");
        notifyInvitingStaff(invite, order, "TEAMMATE_REJECTED", "新队友已拒绝协同邀请");
    }

    @Transactional(rollbackFor = Exception.class)
    public void revoke(Long orderId, Actor actor, Long memberId, String rawReason) {
        Order order = requireOrder(orderId);
        authorize(order, actor, true);
        requireOpen(order);
        requireMutableTeam(orderId);
        String reason = reason(rawReason, false);
        LocalDateTime now = LocalDateTime.now();
        var row = activeMembers(orderId, now).stream()
                .filter(m -> "TEAMMATE".equals(m.getRole()) && Objects.equals(memberId, m.getId()) && "INVITED".equals(m.getStatus()))
                .findFirst().orElseThrow(() -> new BusinessException(409, "邀请已处理或过期"));
        cancel(orderId, actor, row, now, reason);
    }

    /** 用成员记录 ID 定位要撤下的人；校验操作者、订单状态和原因后再处理在队成员。 */
    @Transactional(rollbackFor = Exception.class)
    public void remove(Long orderId, Actor actor, Long memberId, String rawReason) {
        Order order = requireOrder(orderId);
        authorize(order, actor, true);
        requireOpen(order);
        requireMutableTeam(orderId);
        String reason = reason(rawReason, true);
        LocalDateTime now = LocalDateTime.now();
        var active = activeMembers(orderId, now);
        var row = active.stream().filter(m -> "TEAMMATE".equals(m.getRole())
                && Objects.equals(memberId, m.getId()) && "ACCEPTED".equals(m.getStatus()))
                .findFirst().orElseThrow(() -> new BusinessException(409, "队友已变更，请刷新订单"));
        removeAccepted(order, actor, active, row, now, reason);
    }

    @Transactional(rollbackFor = Exception.class)
    public void legacyRemove(Long orderId, Actor actor, Long playerId) {
        Order order = requireOrder(orderId);
        authorize(order, actor, true);
        requireOpen(order);
        requireMutableTeam(orderId);
        LocalDateTime now = LocalDateTime.now();
        var active = activeMembers(orderId, now);
        var matches = active.stream().filter(m -> "TEAMMATE".equals(m.getRole()) && (playerId == null || playerId.equals(m.getPlayerId()))).toList();
        if (matches.size() != 1) throw new BusinessException(409, "队友已变更，请刷新订单并重选");
        var row = matches.get(0);
        if ("INVITED".equals(row.getStatus())) cancel(orderId, actor, row, now, "");
        else removeAccepted(order, actor, active, row, now, "主打手通过旧版入口移除队友");
    }

    private void removeAccepted(Order order, Actor actor, List<OrderPlayer> active, OrderPlayer row, LocalDateTime now, String reason) {
        for (var invitation : List.copyOf(active)) {
            if ("INVITED".equals(invitation.getStatus()) && row.getId().equals(invitation.getReplacesParticipantId())) {
                cancel(order.getId(), actor, invitation, now, "原队友已移除");
                active.remove(invitation);
            }
        }
        changeStatus(members, row, "REPLACED", now);
        active.remove(row);
        OrderTeamShares.validateShares(order, active, config);
        updateReadiness(order, active, now);
        journal().log(order.getId(), actor, "TEAMMATE_REMOVED", "立即移除队友 " + journal().displayName(row.getPlayerId()), reason);
        journal().notice("TEAMMATE_REMOVED", "PLAYER", row.getPlayerId(), order.getId(), "您已退出本单协作");
        if (!"PLAYER".equals(actor.type())) journal().notice("TEAMMATE_REMOVED_STAFF", "PLAYER", order.getPlayerId(),
                order.getId(), "后台已移除队友 " + journal().displayName(row.getPlayerId()));
    }

    private void cancel(Long orderId, Actor actor, OrderPlayer row, LocalDateTime now, String reason) {
        changeStatus(members, row, "CANCELLED", now);
        journal().log(orderId, actor, "TEAMMATE_INVITE_REVOKED", "撤回 " + journal().displayName(row.getPlayerId()) + " 的协同邀请", reason);
        journal().notice("TEAMMATE_INVITE_REVOKED", "PLAYER", row.getPlayerId(), orderId, "您的协同邀请已撤回");
    }

    private Order requireOrder(Long id) {
        // OrderService locks this row in an active transaction, the same lock used by start/complete and settlement.
        Order order = orders.getById(id);
        if (order == null || Integer.valueOf(1).equals(order.getArchived())) throw new BusinessException(404, "订单不存在");
        return order;
    }

    private void requireCooperation() {
        if (!"true".equalsIgnoreCase(config.getConfigValue("order.cooperation.enabled", "true")))
            throw new BusinessException(403, "协同打单功能已关闭");
    }

    private static void requireStaff(Actor actor) {
        if (!isStaff(actor.type())) throw new BusinessException(403, "仅工作人员可直接调整队伍");
    }

    private void requirePrimaryOpen(Order order) {
        if (!Set.of("PAID","ASSIGNED").contains(order.getStatus()) && !OPEN.contains(order.getStatus()))
            throw new BusinessException(409, "当前订单状态不允许更换主打手");
        requireUnsettled(order);
    }

    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public void primary(Long orderId, Actor actor, Primary request) {
        requireStaff(actor);
        Order order = requireOrder(orderId);
        authorize(order, actor, true);
        requirePrimaryOpen(order);
        requireMutableTeam(orderId);
        LocalDateTime now = LocalDateTime.now();
        new OrderTeamPrimaryChange(orders, members, identities, chats, config, journal())
                .apply(order, actor, request, now, activePlayers(orderId, now));
    }

    private static boolean isStaff(String type) {
        return "ADMIN".equals(type) || "CS".equals(type);
    }

    private void authorize(Order order, Actor actor, boolean writing) {
        if (actor.id() != null && "ADMIN".equals(actor.type())) return;
        if (actor.id() != null && "CS".equals(actor.type())) {
            if (writing) csRouting.assertCsCanWriteLockedOrder(order.getId(), actor.id());
            else csRouting.assertCsCanHandleOrder(order.getId(), actor.id());
            return;
        }
        if (actor.id() != null && "PLAYER".equals(actor.type()) && actor.id().equals(order.getPlayerId())) return;
        throw new BusinessException(403, "只有主打手、归属客服或有权限的管理员可以管理协同队伍");
    }

    private void requireMutableTeam(Long orderId) {
        OrderLifecycleGuard.requireFulfillable(jdbc, orderId);
        OrderLifecycleGuard.requireUnbookedFulfillment(jdbc, orderId);
    }

    private void requireOpen(Order order) {
        if (order.getPlayerId() == null || !OPEN.contains(order.getStatus()))
            throw new BusinessException(409, "当前订单状态不允许管理协同队伍");
        requireUnsettled(order);
    }

    private void requireUnsettled(Order order) {
        if (Integer.valueOf(1).equals(order.getSettled())
                || order.getSettleTime() != null || Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT CASE WHEN COUNT(*) > 0 THEN TRUE ELSE FALSE END FROM order_settlement_ledger WHERE order_id=?",
                Boolean.class, order.getId()))) {
            throw new BusinessException(409, "当前订单状态不允许管理协同队伍");
        }
    }

    private LambdaQueryWrapper<OrderPlayer> rows(Long orderId) {
        return new LambdaQueryWrapper<OrderPlayer>().eq(OrderPlayer::getOrderId, orderId).eq(OrderPlayer::getRole, "TEAMMATE");
    }

    private OrderPlayer pending(Long orderId, Long playerId, Long memberId, LocalDateTime now) {
        // Unversioned decisions are unambiguous only for the first invitation to this player.
        if (memberId == null && members.count(rows(orderId).eq(OrderPlayer::getPlayerId, playerId)) > 1)
            throw new BusinessException(409, "邀请已更新，请刷新后选择本次邀请");
        var result = members.getOne(rows(orderId).eq(OrderPlayer::getPlayerId, playerId)
                .eq(OrderPlayer::getStatus, "INVITED").last("FOR UPDATE"));
        if (result == null) throw new BusinessException("未找到有效邀请");
        if (memberId != null && !memberId.equals(result.getId())) throw new BusinessException(409, "邀请已更新，请刷新");
        if (expired(result, now)) throw new BusinessException(409, "邀请已过期");
        return result;
    }

    private List<OrderPlayer> activeMembers(Long orderId, LocalDateTime now) {
        return activePlayers(orderId, now).stream().filter(m -> !"PRIMARY".equals(m.getRole()))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    private List<OrderPlayer> activePlayers(Long orderId, LocalDateTime now) {
        // Do not write here: the expiry worker may independently transition expired invitations.
        return members.list(new LambdaQueryWrapper<OrderPlayer>().eq(OrderPlayer::getOrderId, orderId)
                        .in(OrderPlayer::getStatus, "ACCEPTED", "INVITED"))
                .stream().filter(m -> !"INVITED".equals(m.getStatus()) || !expired(m, now))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    private boolean expired(OrderPlayer row, LocalDateTime now) {
        return row.getInviteDeadline() != null && !row.getInviteDeadline().isAfter(now);
    }

    static void changeStatus(OrderPlayerService members, OrderPlayer member, String status, LocalDateTime now) {
        var update = new LambdaUpdateWrapper<OrderPlayer>().eq(OrderPlayer::getId, member.getId())
                .eq(OrderPlayer::getStatus, member.getStatus()).set(OrderPlayer::getStatus, status)
                .set("ACCEPTED".equals(status) ? OrderPlayer::getAcceptedAt : OrderPlayer::getRejectedAt, now);
        if ("ACCEPTED".equals(status)) update.apply("(invite_deadline IS NULL OR invite_deadline > CURRENT_TIMESTAMP)");
        if (!members.update(update)) throw new BusinessException(409, "队友状态已变化，请刷新订单");
        member.setStatus(status);
    }

    private void updateReadiness(Order order, List<OrderPlayer> active, LocalDateTime now) {
        if ("IN_PROGRESS".equals(order.getStatus())) return;
        String next = acceptedCount(active) < required(order) ? "WAITING_TEAMMATE" : "ACCEPTED";
        if (next.equals(order.getStatus())) return;
        if (!orders.update(new LambdaUpdateWrapper<Order>().eq(Order::getId, order.getId()).set(Order::getStatus, next)
                .set(Order::getTeammateDeadline, "WAITING_TEAMMATE".equals(next) ? now.plusHours(2) : null)
                .set(Order::getUpdatedAt, now))) throw new BusinessException(409, "订单状态已变化");
        order.setStatus(next);
    }

    static int required(Order order) { return Math.max(0, Optional.ofNullable(order.getRequiredPlayerCount()).orElse(1) - 1); }
    private static int capacity(Order order) { return Math.max(1, required(order)); }
    static long acceptedCount(List<OrderPlayer> roster) {
        return roster.stream().filter(m -> "TEAMMATE".equals(m.getRole()) && "ACCEPTED".equals(m.getStatus())).count();
    }

    private int maxConcurrent() {
        return OrderAssignmentRules.maxConcurrent(config);
    }

    static String reason(String raw, boolean required) {
        String value = raw == null ? "" : raw.strip();
        if ((required && value.isBlank()) || value.length() > 200)
            throw new BusinessException(400, "请填写不超过 200 字的操作原因");
        return value;
    }

    private void notifyInvitingStaff(OrderPlayer invitation, Order order, String event, String message) {
        String role = invitation.getInvitedByType();
        if ("ADMIN".equals(role) || ("CS".equals(role) && Objects.equals(invitation.getInvitedBy(), csRouting.orderCsId(order.getId())))) {
            journal().notice(event, role, invitation.getInvitedBy(), order.getId(), message);
        }
    }

    private OrderTeamJournal journal() { return new OrderTeamJournal(progress, events, identities); }
}
