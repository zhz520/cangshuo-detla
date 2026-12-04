package com.delta.message.service.impl;

import com.delta.common.tenant.BackgroundJobOutcome;
import org.springframework.context.ApplicationEventPublisher;

import cn.binarywang.wx.miniapp.api.WxMaService;
import cn.binarywang.wx.miniapp.bean.WxMaSubscribeMessage;
import com.delta.message.entity.SubscribeMessageLog;
import com.delta.message.service.SubscribeMessageLogService;
import com.delta.message.service.WxSubscribeMessageService;
import com.delta.player.entity.Player;
import com.delta.player.service.PlayerService;
import com.delta.user.entity.User;
import com.delta.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import com.delta.common.tenant.TenantWxMaServiceProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class WxSubscribeMessageServiceImpl implements WxSubscribeMessageService {
    @org.springframework.beans.factory.annotation.Autowired private ApplicationEventPublisher outcomes;

    private final ObjectProvider<TenantWxMaServiceProvider> wxMaServiceProvider;
    private final UserService userService;
    private final PlayerService playerService;
    private final SubscribeMessageLogService subscribeMessageLogService;

    // 只在当前租户的小程序客户端、模板和收件人标识均可用时发送；发送失败单独记录结果。
    @Async
    @Override
    public void sendAsync(String userType, Long userId, String templateId,
                          Map<String, String> data, String page) {
        if (templateId == null || templateId.startsWith("YOUR_TEMPLATE_ID")) {
            log.debug("模板ID未配置，跳过微信订阅消息");
            return;
        }

        TenantWxMaServiceProvider tenantWxMa = wxMaServiceProvider.getIfAvailable();
        WxMaService wxMaService = tenantWxMa == null ? null : tenantWxMa.get();
        if (wxMaService == null) {
            log.debug("微信小程序未启用，跳过订阅消息");
            return;
        }

        String openid = resolveOpenid(userType, userId);
        if (openid == null || openid.isEmpty()) {
            log.warn("未找到订阅收件人，跳过微信订阅消息: userId={}", userId);
            return;
        }

        // 构建订阅消息
        WxMaSubscribeMessage message = new WxMaSubscribeMessage();
        message.setToUser(openid);
        message.setTemplateId(templateId);
        message.setPage(page);
        message.setMiniprogramState("formal"); // formal=正式版, developer=开发版, trial=体验版

        List<WxMaSubscribeMessage.MsgData> msgDataList = new ArrayList<>();
        if (data != null) {
            data.forEach((key, value) -> {
                WxMaSubscribeMessage.MsgData msgData = new WxMaSubscribeMessage.MsgData();
                msgData.setName(key);
                msgData.setValue(value);
                msgDataList.add(msgData);
            });
        }
        message.setData(msgDataList);

        // 发送并记录日志
        SubscribeMessageLog logEntity = new SubscribeMessageLog();
        logEntity.setUserType(userType);
        logEntity.setUserId(userId);
        logEntity.setTemplateId(templateId);
        // The delivery payload belongs to the outbound message, not the audit record.
        logEntity.setData("{}");
        logEntity.setCreatedAt(LocalDateTime.now());

        try {
            wxMaService.getMsgService().sendSubscribeMsg(message);
            logEntity.setStatus("SUCCESS");
            log.info("微信订阅消息发送成功: userType={}, userId={}", userType, userId);
        } catch (Exception e) {
            BackgroundJobOutcome.record(outcomes, "subscribe-send", "handled_failure");
            logEntity.setStatus("FAIL");
            logEntity.setErrorMsg("SUBSCRIBE_SEND_FAILED");
            log.error("微信订阅消息发送失败: userType={}, userId={}, errorType={}",
                    userType, userId, e.getClass().getSimpleName());
        }

        try {
            subscribeMessageLogService.save(logEntity);
        } catch (Exception e) {
            BackgroundJobOutcome.record(outcomes, "subscribe-log", "handled_failure");
            log.error("保存订阅消息日志失败: errorType={}", e.getClass().getSimpleName());
        }
    }

    /**
     * 根据 userType 查询对应的 openid
     */
    private String resolveOpenid(String userType, Long userId) {
        if (userId == null) return null;
        if ("USER".equals(userType)) {
            User user = userService.getById(userId);
            return user != null ? user.getOpenid() : null;
        } else if ("PLAYER".equals(userType)) {
            Player player = playerService.getById(userId);
            return player != null ? player.getOpenid() : null;
        }
        return null;
    }
}
