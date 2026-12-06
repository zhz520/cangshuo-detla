package com.delta.admin.observability;

import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.OutputStreamAppender;
import ch.qos.logback.core.read.ListAppender;
import cn.binarywang.wx.miniapp.api.WxMaService;
import cn.binarywang.wx.miniapp.bean.WxMaSubscribeMessage;
import com.delta.common.exception.BusinessException;
import com.delta.common.exception.GlobalExceptionHandler;
import com.delta.common.observability.LogContext;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantWxMaServiceProvider;
import com.delta.message.entity.SubscribeMessageLog;
import com.delta.message.service.SubscribeMessageLogService;
import com.delta.message.service.impl.WxSubscribeMessageServiceImpl;
import com.delta.pay.controller.PayController;
import com.delta.pay.service.PaymentService;
import com.delta.player.service.PlayerService;
import com.delta.user.entity.User;
import com.delta.user.service.UserService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SensitiveLogTest {
    @Test
    void bothConfiguredSinksRedactPayloadsAndNestedExceptionsWithoutLosingCorrelation(@TempDir Path temp) throws Exception {
        // Private logger context: don't change the process-wide logger or console.
        var context = new LoggerContext();
        context.setMDCAdapter(MDC.getMDCAdapter());
        context.putProperty("LOG_PATH", temp.toString());
        var config = new JoranConfigurator();
        config.setContext(context);
        try {
            config.doConfigure(getClass().getResource("/logback-spring.xml"));
            assertThat(context.getLogger("cn.binarywang.wx.miniapp.api.impl.BaseWxMaServiceImpl").isWarnEnabled()).isFalse();
            var root = context.getLogger("ROOT");
            var console = (OutputStreamAppender<ILoggingEvent>) root.getAppender("CONSOLE");
            var bytes = new ByteArrayOutputStream();
            console.setOutputStream(bytes);
            var log = context.getLogger("com.delta.observability.probe");
            var trace = LogContext.request();
            String bare = "o" + "x".repeat(27), phone = "13" + "0".repeat(9);
            try (var tenant = TenantContext.open("alpha"); var ignored = trace.open()) {
                log.info("delivery ok count={}", 2);
                log.warn("provider response {}", "{\"OpenID\":\"fixture-open\",\"phoneNumber\":\"fixture-phone\"}");
                log.warn("Authorization: Bearer {}", "fixture-bearer");
                log.warn("callback?access_token={}", "fixture-token");
                log.warn("provider identifier {}", bare);
                log.warn("delivery recipient {}", phone);
                log.warn("SDK failed", new IllegalStateException("fixture-top",
                        new IllegalArgumentException("fixture-nested")));
            }
            for (var rendered : new String[] { bytes.toString(StandardCharsets.UTF_8),
                    Files.readString(temp.resolve("delta-game.log")) }) {
                assertThat(rendered).contains("traceId=" + trace.traceId() + " tenantId=alpha role=ANONYMOUS",
                                "delivery ok count=2", "[sensitive details omitted]", "SDK failed",
                                "IllegalStateException", "IllegalArgumentException")
                        .doesNotContain("fixture-open", "fixture-phone", "fixture-bearer", "fixture-token",
                                bare, phone, "fixture-top", "fixture-nested", "PARSER_ERROR");
            }
        } finally {
            context.stop();
        }
    }

    @Test
    void mybatisCannotBypassAppendersAndPrintBindValuesInEitherProfile() {
        for (String profile : new String[]{"dev", "prod"}) {
            var yaml = new org.springframework.beans.factory.config.YamlPropertiesFactoryBean();
            yaml.setResources(new org.springframework.core.io.ClassPathResource("application-" + profile + ".yml"));
            assertThat(yaml.getObject().getProperty("mybatis-plus.configuration.log-impl"))
                    .isEqualTo(org.apache.ibatis.logging.nologging.NoLoggingImpl.class.getName());
        }
    }

    @Test
    void httpFailuresNeverCopyOpaqueExceptionOrRawPathIntoEvent() {
        var logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(GlobalExceptionHandler.class);
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            var request = new MockHttpServletRequest("POST", "/callback/fixture-path-secret");
            var exception = new BusinessException(409, "fixture-opaque-provider-detail");
            var handler = new GlobalExceptionHandler();
            assertThat(handler.handleBusiness(exception, request).getCode()).isEqualTo(409);
            assertThat(handler.handleException(new IllegalStateException("fixture-opaque-secret"), request).getCode()).isEqualTo(500);
            assertThat(events.list).hasSize(2);
            assertThat(events.list.get(0).getFormattedMessage()).contains("409");
            assertThat(events.list.get(1).getFormattedMessage()).contains("IllegalStateException");
            assertThat(events.list).allSatisfy(event -> {
                assertThat(event.getFormattedMessage()).doesNotContain("fixture-");
                assertThat(event.getThrowableProxy()).isNull();
            });
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }

    @Test
    void paymentCallbackDoesNotLogUnverifiedHeaderOrProviderReason() {
        var payments = mock(PaymentService.class);
        var controller = new PayController(payments, null, null, null, null, null, null, null, null);
        var request = new MockHttpServletRequest();
        request.addHeader("Wechatpay-Serial", "fixture-opaque-header");
        var logger = (ch.qos.logback.classic.Logger) LoggerFactory.getLogger(PayController.class);
        var events = new ListAppender<ILoggingEvent>();
        events.start();
        logger.addAppender(events);
        try {
            assertThat(controller.wxNotify(request, "fixture-body").getStatusCode().value()).isEqualTo(200);
            doThrow(new IllegalArgumentException("fixture-provider-secret")).when(payments)
                    .handleWxRefundV3Notify(any(), any(), isNull(), isNull(), isNull());
            assertThat(controller.refundNotify(request, "fixture-body").getStatusCode().value()).isEqualTo(500);
            assertThat(events.list).hasSize(2).allSatisfy(event -> {
                assertThat(event.getFormattedMessage()).doesNotContain("fixture-");
                assertThat(event.getThrowableProxy()).isNull();
            });
        } finally {
            logger.detachAppender(events);
            events.stop();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void outboundSubscriptionStillUsesItsRecipientButAuditStoresNeitherBodyNorProviderError() throws Exception {
        var provider = mock(ObjectProvider.class);
        var tenantWx = mock(TenantWxMaServiceProvider.class);
        var wx = mock(WxMaService.class, RETURNS_DEEP_STUBS);
        when(provider.getIfAvailable()).thenReturn(tenantWx);
        when(tenantWx.get()).thenReturn(wx);
        var users = mock(UserService.class);
        var user = new User();
        user.setOpenid("fixture-recipient");
        when(users.getById(7L)).thenReturn(user);
        var audit = mock(SubscribeMessageLogService.class);
        var sender = new WxSubscribeMessageServiceImpl(provider, users, mock(PlayerService.class), audit);
        var messages = wx.getMsgService();
        doThrow(new IllegalStateException("fixture-opaque-provider-detail")).when(messages).sendSubscribeMsg(any());

        sender.sendAsync("USER", 7L, "fixture-template", Map.of("thing1", "fixture-private-data"), "fixture-page");
        var sent = ArgumentCaptor.forClass(WxMaSubscribeMessage.class);
        verify(messages).sendSubscribeMsg(sent.capture());
        assertThat(sent.getValue().getToUser()).isEqualTo("fixture-recipient");
        assertThat(sent.getValue().getData().get(0).getValue()).isEqualTo("fixture-private-data");
        var saved = ArgumentCaptor.forClass(SubscribeMessageLog.class);
        verify(audit).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo("FAIL");
        assertThat(saved.getValue().getData()).isEqualTo("{}");
        assertThat(saved.getValue().getErrorMsg()).isEqualTo("SUBSCRIBE_SEND_FAILED");
    }
}
