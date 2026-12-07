package com.delta.notification.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DefaultUserAccountTodoQueryTest {
    @Mock WechatWebLoginService wechatLogin;
    @Mock OfficialWechatService officialWechat;
    @InjectMocks DefaultUserAccountTodoQuery query;

    @Test
    void returnsBothFlagsFromLiveAccountAndNoticeState() {
        when(wechatLogin.needsPasswordSetup(42L)).thenReturn(true);
        when(officialWechat.needsNotificationBinding("USER", 42L)).thenReturn(true);

        var status = query.evaluate(42L);
        assertThat(status.needsPassword()).isTrue();
        assertThat(status.needsWechatNotice()).isTrue();
    }

    @Test
    void isolatesErrorsPerCheckWithoutFailingWorkbench() {
        when(wechatLogin.needsPasswordSetup(43L)).thenThrow(new IllegalStateException("account unavailable"));
        when(officialWechat.needsNotificationBinding("USER", 43L)).thenReturn(true);

        var status = query.evaluate(43L);
        assertThat(status.needsPassword()).isFalse();
        assertThat(status.needsWechatNotice()).isTrue();
    }
}
