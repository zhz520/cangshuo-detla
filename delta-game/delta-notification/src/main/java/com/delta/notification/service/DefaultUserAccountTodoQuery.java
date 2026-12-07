package com.delta.notification.service;

import com.delta.common.workbench.UserAccountTodoQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** Projects customer onboarding requirements into workbench pending tasks using live security & notice state. */
@Service
@RequiredArgsConstructor
public class DefaultUserAccountTodoQuery implements UserAccountTodoQuery {
    private final WechatWebLoginService wechatLogin;
    private final OfficialWechatService officialWechat;

    @Override
    public Status evaluate(long userId) {
        boolean needsPassword = false;
        try {
            needsPassword = wechatLogin.needsPasswordSetup(userId);
        } catch (Exception ignored) {
            // Unavailable or deleted account should not fail workbench reads.
        }
        boolean needsWechatNotice = false;
        try {
            needsWechatNotice = officialWechat.needsNotificationBinding("USER", userId);
        } catch (Exception ignored) {
            // Unavailable notification configuration should not fail workbench reads.
        }
        return new Status(needsPassword, needsWechatNotice);
    }
}
