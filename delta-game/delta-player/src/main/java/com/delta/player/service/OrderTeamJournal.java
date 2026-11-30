package com.delta.player.service;

import com.delta.common.event.BusinessEvent;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.order.entity.OrderProgress;
import com.delta.order.entity.Order;
import com.delta.order.entity.OrderPlayer;
import com.delta.order.service.OrderProgressService;
import org.springframework.context.ApplicationEventPublisher;
import java.time.LocalDateTime;

/** Audit and targeted notifications for player and staff team changes. */
record OrderTeamJournal(OrderProgressService progress, ApplicationEventPublisher events, CrossModuleMapper identities) {
    void directChange(Order order, OrderTeamService.Actor actor, OrderPlayer invitation, OrderPlayer outgoing, String reason) {
        Long orderId=order.getId();
        String name=displayName(invitation.getPlayerId());
        String detail = outgoing == null ? "已添加协同打手 " + name : name + " 已接替 " + displayName(outgoing.getPlayerId());
        log(orderId, actor, outgoing == null ? "TEAMMATE_ADDED" : "TEAMMATE_REPLACED", detail, reason);
        notice("TEAMMATE_ADDED", "PLAYER", invitation.getPlayerId(), orderId, "后台已将您加入本单协作");
        notice("TEAMMATE_CHANGED", "PLAYER", order.getPlayerId(), orderId, detail);
        if (outgoing != null) notice("TEAMMATE_REMOVED", "PLAYER", outgoing.getPlayerId(), orderId, "您已退出本单协作");
    }

    String displayName(Long id) {
        String name = identities.selectPlayerNickname(id);
        return name == null || name.isBlank() ? "打手 #" + id : name;
    }

    void log(Long id, OrderTeamService.Actor actor, String action, String text, String reason) {
        OrderProgress entry = new OrderProgress();
        entry.setOrderId(id);
        entry.setType(action);
        entry.setOperatorType(actor.type());
        entry.setOperatorId(actor.id());
        entry.setContent(text);
        if (!reason.isBlank()) entry.setRemark(reason);
        entry.setCreatedAt(LocalDateTime.now());
        if (!progress.save(entry)) throw new BusinessException(409, "未能记录协作变更，请重试");
    }

    void notice(String type, String role, Long recipient, Long orderId, String message) {
        if (recipient != null) events.publishEvent(new BusinessEvent(this, type, role, recipient, orderId, message));
    }
}
