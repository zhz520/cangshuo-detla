package com.delta.player.controller;

import com.delta.player.service.PlayerOrderReplacementService;
import com.delta.player.service.PlayerOrderHallService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.utils.ImageListUtils;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.order.entity.OrderProgress;
import com.delta.order.service.OrderPlayerService;
import com.delta.order.service.OrderProgressService;
import com.delta.order.service.OrderService;
import com.delta.player.entity.Player;
import com.delta.player.service.PlayerService;
import com.delta.player.service.OrderTeamService;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 打手订单操作接口（接单/拒绝指派/队友邀请）
 */
@RestController
@Import({PlayerOrderHallService.class, PlayerOrderReplacementService.class})
@RequestMapping("/player/order")
@RequiredArgsConstructor
public class PlayerOrderController {
    private final PlayerOrderHallService hallService;
    private final PlayerOrderReplacementService replacements;
    private final OrderService orderService;
    private final OrderPlayerService orderPlayerService;
    private final OrderProgressService orderProgressService;
    private final PlayerService playerService;
    private final OrderTeamService teamwork;
    private final ApplicationEventPublisher eventPublisher;

    public record ReplaceTeammateRequest(Long teammatePlayerId) {}

    public record AcceptRequest(String captchaId,String captchaCode,String deviceId) {}

    @GetMapping("/{orderId}/accept-challenge")
    public R<java.util.Map<String,Object>> challenge(@PathVariable Long orderId,
            @RequestParam(required=false) String deviceId,jakarta.servlet.http.HttpServletRequest request,
            jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store, private");
        response.setHeader("Pragma", "no-cache");
        return R.ok(hallService.challenge(orderId, deviceId, request.getHeader("User-Agent"), request.getRemoteAddr()));
    }

    /**
     * 接单大厅：浏览可接订单。
     * categoryIds：可选，逗号分隔的分类 id（主分类+子分类），筛选该主分类下所有子分类订单。
     */
    @GetMapping("/hall")
    public R<Page<Order>> hall(PageQuery query,
                               @RequestParam(required = false) String categoryIds) {
        return R.ok(hallService.hall(query, categoryIds));
    }

    /**
     * 队友邀请列表（支持 type=received/sent）
     */
    @GetMapping("/invite-list")
    public R<List<OrderPlayer>> inviteList(@RequestParam(defaultValue = "received") String type) {
        Long playerId = SecurityUtils.getUserId();
        LambdaQueryWrapper<OrderPlayer> w = new LambdaQueryWrapper<OrderPlayer>()
                .eq(OrderPlayer::getRole, "TEAMMATE")
                .orderByDesc(OrderPlayer::getId);
        if ("sent".equals(type)) {
            w.eq(OrderPlayer::getInvitedBy, playerId).and(actor -> actor.isNull(OrderPlayer::getInvitedByType)
                    .or().eq(OrderPlayer::getInvitedByType, "PLAYER"));
        } else {
            w.eq(OrderPlayer::getPlayerId, playerId);
        }
        List<OrderPlayer> list = orderPlayerService.list(w);
        // 富化展示字段
        LocalDateTime now = LocalDateTime.now();
        for (OrderPlayer op : list) {
            if ("INVITED".equals(op.getStatus()) && op.getInviteDeadline() != null && !op.getInviteDeadline().isAfter(now))
                op.setStatus("EXPIRED");
            // 邀请人信息
            if ("ADMIN".equals(op.getInvitedByType()) || "CS".equals(op.getInvitedByType())) {
                op.setFromNickname("平台工作人员");
            } else if (op.getInvitedBy() != null) {
                Player from = playerService.getById(op.getInvitedBy());
                if (from != null) {
                    op.setFromNickname(from.getNickname());
                    op.setFromAvatar(from.getAvatar());
                }
            }
            // 被邀请人信息
            Player to = playerService.getById(op.getPlayerId());
            if (to != null) {
                op.setToNickname(to.getNickname());
                op.setToAvatar(to.getAvatar());
            }
            // 订单号
            Order order = orderService.getById(op.getOrderId());
            if (order != null) {
                op.setOrderNo(order.getOrderNo());
            }
        }
        return R.ok(list);
    }

    /**
     * 查看订单进度（打手端）
     */
    @GetMapping("/{orderId}/progress")
    public R<java.util.List<OrderProgress>> viewProgress(@PathVariable Long orderId) {
        Order order=orderService.getById(orderId);Long id=SecurityUtils.getUserId();
        boolean teammate=orderPlayerService.count(new LambdaQueryWrapper<OrderPlayer>().eq(OrderPlayer::getOrderId,orderId).eq(OrderPlayer::getPlayerId,id).eq(OrderPlayer::getStatus,"ACCEPTED"))>0;
        if(order==null || !id.equals(order.getPlayerId()) && !teammate) return R.fail(404,"订单不存在");
        List<OrderProgress> history = orderProgressService.list(new LambdaQueryWrapper<OrderProgress>()
                .eq(OrderProgress::getOrderId, orderId).orderByAsc(OrderProgress::getCreatedAt));
        history.forEach(entry -> {
            if (entry.getType() != null && entry.getType().startsWith("TEAMMATE_")) entry.setRemark(null);
        });
        return R.ok(history);
    }

    /**
     * 打手接单（校验打手状态后委托给OrderService）
     */
    @PostMapping("/{orderId}/accept")
    public R<Void> accept(@PathVariable Long orderId,@RequestBody(required=false) AcceptRequest body,
            jakarta.servlet.http.HttpServletRequest request) {
        orderService.acceptOrder(orderId,SecurityUtils.getUserId(),body==null?null:body.captchaId(),
                body==null?null:body.captchaCode(),body==null?null:body.deviceId(),request.getHeader("User-Agent"),request.getRemoteAddr());
        return R.ok();
    }

    /**
     * 打手拒绝指派
     */
    @PostMapping("/{orderId}/reject-assign")
    public R<Void> rejectAssign(@PathVariable Long orderId,
                                 @RequestBody(required = false) java.util.Map<String, String> body,
                                 @RequestParam(value = "reason", required = false) String reasonParam) {
        Long playerId = SecurityUtils.getUserId();
        String reason = reasonParam;
        if (reason == null && body != null) {
            reason = body.getOrDefault("reason", "");
        }
        if (reason == null) reason = "";
        reason=reason.trim();
        if(reason.length()>500) return R.fail(400,"拒绝原因不能超过500字");
        orderService.rejectAssign(orderId, playerId, reason);
        return R.ok();
    }

    @PostMapping("/{orderId}/invite-teammate")
    public R<Void> inviteTeammate(@PathVariable Long orderId, @RequestBody OrderTeamService.Invite request) {
        teamwork.invite(orderId, playerActor(), request);
        return R.ok();
    }

    @PostMapping("/{orderId}/accept-invite")
    public R<Void> acceptInvite(@PathVariable Long orderId, @RequestBody(required=false) OrderTeamService.Decision request) {
        teamwork.accept(orderId, SecurityUtils.getUserId(), request==null ? null : request.memberId());
        return R.ok();
    }

    @PostMapping("/{orderId}/reject-invite")
    public R<Void> rejectInvite(@PathVariable Long orderId, @RequestBody(required=false) OrderTeamService.Decision request) {
        teamwork.reject(orderId, SecurityUtils.getUserId(), request==null ? null : request.memberId());
        return R.ok();
    }

    @GetMapping("/teammate/available")
    public R<OrderTeamService.Candidates> availableTeammates(PageQuery query, @RequestParam Long orderId,
            @RequestParam(required = false) String keyword) {
        return R.ok(teamwork.candidates(orderId, playerActor(), query.getPageNum(), query.getPageSize(), keyword));
    }

    /**
     * 打手开始服务（仅主接打手可操作）
     */
    @PostMapping("/{orderId}/start")
    public R<Void> startService(@PathVariable Long orderId) {
        Long playerId = SecurityUtils.getUserId();
        orderService.startOrder(orderId, playerId);
        return R.ok();
    }

    /**
     * 打手标记完成（仅主接打手可操作）
     */
    @PostMapping("/{orderId}/complete")
    public R<Void> completeService(@PathVariable Long orderId,
                                   @RequestBody(required = false) ProgressRequest req) {
        Long playerId = SecurityUtils.getUserId();
        orderService.completeOrder(orderId, playerId, req != null ? req.getImages() : null);
        return R.ok();
    }

    /**
     * 打手更新服务进度
     */
    @PostMapping("/{orderId}/progress")
    public R<Void> updateProgress(@PathVariable Long orderId, @RequestBody ProgressRequest req) {
        Long playerId = SecurityUtils.getUserId();
        // 校验操作者是该订单的参与打手
        long isMember = orderPlayerService.count(new LambdaQueryWrapper<OrderPlayer>()
                .eq(OrderPlayer::getOrderId, orderId)
                .eq(OrderPlayer::getPlayerId, playerId)
                .eq(OrderPlayer::getStatus, "ACCEPTED"));
        if (isMember == 0) return R.fail("您不是该订单的参与打手");
        Order order = orderService.getById(orderId);
        if (order == null || !"IN_PROGRESS".equals(order.getStatus())) {
            return R.fail("订单状态不允许更新进度");
        }
        String content = req == null || req.getContent() == null ? "" : req.getContent().trim();
        if (content.length() > 2000) return R.fail(400,"进度内容不能超过2000字");
        String images;
        try { images = ImageListUtils.normalizeLocal(req == null ? null : req.getImages(), 9); }
        catch (BusinessException error) { return R.fail(error.getCode(), error.getMessage()); }
        if (content.isEmpty() && images == null) return R.fail(400,"请填写进度或上传图片");
        OrderProgress progress = new OrderProgress();
        progress.setOrderId(orderId);
        progress.setType("PROGRESS_UPDATE");
        progress.setOperatorType("PLAYER");
        progress.setOperatorId(playerId);
        progress.setContent(content.isEmpty() ? null : content);
        progress.setImages(images);
        progress.setCreatedAt(LocalDateTime.now());
        orderProgressService.save(progress);
        // 通知用户
        eventPublisher.publishEvent(new BusinessEvent(this, "PROGRESS_UPDATE",
                "USER", order.getUserId(), orderId, "打手更新了服务进度"));
        return R.ok();
    }

    /**
     * 换人—换自己：主接单员退出，订单回到接单大厅
     */
    @PostMapping("/{orderId}/replace-self")
    public R<Void> replaceSelf(@PathVariable Long orderId) {
        return replacements.returnToHall(orderId);
    }

    /**
     * 换人—两个都换：主接单员+队友全部退出
     */
    @PostMapping("/{orderId}/replace-all")
    public R<Void> replaceAll(@PathVariable Long orderId) {
        return replacements.returnToHall(orderId);
    }

    /** Compatibility for older H5 assets that only provide an immediate removal action. */
    @PostMapping("/{orderId}/replace-teammate")
    public R<Void> replaceTeammate(@PathVariable Long orderId,
                                   @RequestBody(required = false) ReplaceTeammateRequest request) {
        teamwork.legacyRemove(orderId, playerActor(), request == null ? null : request.teammatePlayerId());
        return R.ok();
    }

    @PostMapping("/{orderId}/teammates/{memberId}/revoke")
    public R<Void> revokeTeammate(@PathVariable Long orderId, @PathVariable Long memberId) {
        teamwork.revoke(orderId, playerActor(), memberId, null);
        return R.ok();
    }

    @PostMapping("/{orderId}/teammates/{memberId}/remove")
    public R<Void> removeTeammate(@PathVariable Long orderId, @PathVariable Long memberId,
                                  @RequestBody OrderTeamService.Reason request) {
        teamwork.remove(orderId, playerActor(), memberId, request == null ? null : request.reason());
        return R.ok();
    }

    private OrderTeamService.Actor playerActor() {
        return new OrderTeamService.Actor("PLAYER", SecurityUtils.getUserId());
    }

    @Data
    public static class ProgressRequest {
        private String content;
        private String images;
    }

}
