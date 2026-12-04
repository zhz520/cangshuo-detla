package com.delta.message.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.delta.common.domain.PageQuery;
import com.delta.common.domain.R;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.security.utils.SecurityUtils;
import com.delta.common.chat.util.ChatParticipantId;
import com.delta.message.entity.SystemNotification;
import com.delta.message.service.SystemNotificationService;
import com.delta.user.entity.UserSubscribe;
import com.delta.user.service.UserSubscribeService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;

// 收件人类型和编号取自登录身份；通知列表的类型参数只筛业务分类，不切换收件人。
@RestController
@RequestMapping("/message")
@RequiredArgsConstructor
public class MessageController {
    private final SystemNotificationService systemNotificationService;
    private final UserSubscribeService userSubscribeService;
    private final CrossModuleMapper crossModuleMapper;

    /** 系统通知列表（原 message/list，按接收者维度） */
    @GetMapping("/list")
    public R<Page<SystemNotification>> list(PageQuery query,
                                            @RequestParam(value = "type", required = false) String type,
                                            @RequestParam(value = "userType", required = false) String userType) {
        return R.ok(systemNotificationService.inbox(resolveReceiverType(), SecurityUtils.getUserId(),
                query.getPageNum(), query.getPageSize(), type != null ? type : userType));
    }

    /** 系统通知未读数（原 message/unread-count） */
    @GetMapping("/unread-count")
    public R<Integer> unreadCount(@RequestParam(value = "type", required = false) String type,
                                  @RequestParam(value = "userType", required = false) String userType) {
        String receiverType = resolveReceiverType();
        Long receiverId = SecurityUtils.getUserId();
        return R.ok(systemNotificationService.unreadCount(receiverType, receiverId));
    }

    /**
     * 提醒汇总：系统通知未读 + 聊天消息未读（分离展示用）
     * 用户端/打手端：systemUnread, messageUnread
     */
    @GetMapping("/remind")
    public R<Map<String, Object>> remind() {
        String receiverType = resolveReceiverType();
        Long receiverId = SecurityUtils.getUserId();
        long encodedId = ChatParticipantId.encode(receiverType, receiverId);
        String excludeSenderType = "CS".equals(receiverType) || "ADMIN".equals(receiverType) ? "CS" : receiverType;

        int systemUnread = systemNotificationService.unreadCount(receiverType, receiverId);
        int messageUnread = crossModuleMapper.selectTotalChatUnread(encodedId, excludeSenderType);

        Map<String, Object> map = new HashMap<>();
        map.put("systemUnread", systemUnread);
        map.put("messageUnread", messageUnread);
        return R.ok(map);
    }

    @PostMapping("/read/{id}")
    public R<Void> markRead(@PathVariable Long id) {
        return systemNotificationService.markRead(resolveReceiverType(), SecurityUtils.getUserId(), id)
                ? R.ok() : R.fail(404, "通知不存在");
    }

    @PostMapping("/read-all")
    public R<Void> markAllRead(@RequestBody(required = false) Map<String, String> body,
                               @RequestParam(value = "userType", required = false) String userTypeParam) {
        String receiverType = resolveReceiverType();
        Long receiverId = SecurityUtils.getUserId();
        systemNotificationService.markAllRead(receiverType, receiverId);
        return R.ok();
    }

    // 记录当前用户对指定小程序模板的授权反馈，不在此处投递消息。
    @PostMapping("/subscribe/report")
    public R<Void> reportSubscribe(@RequestBody Map<String, String> body) {
        String templateId = body.get("templateId");
        String status = body.get("status");
        if (templateId == null) return R.fail("templateId不能为空");
        Long userId = SecurityUtils.getUserId();
        int statusVal = "accept".equals(status) ? 1 : 0;
        var existing = userSubscribeService.getOne(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<UserSubscribe>()
                        .eq(UserSubscribe::getUserId, userId)
                        .eq(UserSubscribe::getTemplateId, templateId));
        if (existing != null) {
            existing.setStatus(statusVal);
            userSubscribeService.updateById(existing);
        } else {
            UserSubscribe sub = new UserSubscribe();
            sub.setUserId(userId);
            sub.setTemplateId(templateId);
            sub.setStatus(statusVal);
            userSubscribeService.save(sub);
        }
        return R.ok();
    }

    private String resolveReceiverType() {
        String t = SecurityUtils.getUserType();
        return t != null ? t.toUpperCase() : "USER";
    }
}
