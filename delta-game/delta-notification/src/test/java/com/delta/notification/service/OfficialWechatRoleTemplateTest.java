package com.delta.notification.service;

import com.alibaba.fastjson2.JSONObject;
import com.delta.platform.PlatformService;
import com.delta.common.security.service.StaffPermissions;
import com.delta.system.service.SysConfigService;
import com.delta.notification.service.OfficialWechatService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Map;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OfficialWechatRoleTemplateTest {
    @Mock JdbcTemplate jdbc;
    @Mock SysConfigService configs;
    @Mock StaffPermissions permissions;
    @Mock PlatformService platform;
    @Mock StringRedisTemplate redis;

    private OfficialWechatService service;

    @BeforeEach
    void setUp() {
        service = new OfficialWechatService(jdbc, mock(WechatNotificationSender.class), mock(WechatOpenPlatformClient.class),
                configs, new NotificationTemplateDataService(jdbc), permissions, platform, redis);
    }

    @Test
    void customerPlayerAdminAndCsResolveDifferentTemplateIds() {
        when(configs.getConfigValue("wechat.official.templates.user", "{}"))
                .thenReturn("{\"new_order\":{\"templateId\":\"user-order\",\"fields\":{\"thing1\":\"message\"}}}");
        when(configs.getConfigValue("wechat.official.templates.player", "{}"))
                .thenReturn("{\"new_order\":{\"templateId\":\"player-order\",\"fields\":{\"thing1\":\"message\"}}}");
        when(configs.getConfigValue("wechat.official.templates.admin", "{}"))
                .thenReturn("{\"new_order\":{\"templateId\":\"admin-order\",\"fields\":{\"thing1\":\"message\"}}}");
        when(configs.getConfigValue("wechat.official.templates.cs", "{}"))
                .thenReturn("{\"new_order\":{\"templateId\":\"cs-order\",\"fields\":{\"thing1\":\"message\"}}}");

        assertThat(service.templateFor("USER", "new_order").getString("templateId")).isEqualTo("user-order");
        assertThat(service.templateFor("PLAYER", "new_order").getString("templateId")).isEqualTo("player-order");
        assertThat(service.templateFor("ADMIN", "new_order").getString("templateId")).isEqualTo("admin-order");
        assertThat(service.templateFor("CS", "new_order").getString("templateId")).isEqualTo("cs-order");
        assertThat(service.templateFor("BOTH", "new_order").getString("templateId")).isEqualTo("admin-order");
    }

    @Test
    void legacyTemplateStillWorksWhenARoleHasNoDedicatedMapping() {
        when(configs.getConfigValue("wechat.official.templates.user", "{}")).thenReturn("{}");
        when(configs.getConfigValue("wechat.official.template.new_order", "{}"))
                .thenReturn("{\"templateId\":\"legacy-order\",\"fields\":{\"thing1\":\"message\"}}");

        JSONObject template = service.templateFor("USER", "new_order");

        assertThat(template.getString("templateId")).isEqualTo("legacy-order");
    }

    @Test
    void officialTemplateFieldsUseTheirCurrentLengthLimits() {
        assertThat(OfficialWechatMessageRenderer.maxFieldLength("thing1")).isEqualTo(20);
        assertThat(OfficialWechatMessageRenderer.maxFieldLength("character_string2")).isEqualTo(32);
        assertThat(OfficialWechatMessageRenderer.maxFieldLength("time6")).isEqualTo(64);
        assertThat(OfficialWechatMessageRenderer.maxFieldLength("amount3")).isEqualTo(20);
        assertThat(OfficialWechatMessageRenderer.maxFieldLength("phone_number1")).isEqualTo(17);
        assertThat(OfficialWechatMessageRenderer.maxFieldLength("car_number1")).isEqualTo(8);
        assertThat(OfficialWechatMessageRenderer.maxFieldLength("const1")).isEqualTo(20);
        assertThat(OfficialWechatMessageRenderer.maxFieldLength("phrase1")).isEqualTo(5);
        assertThat(OfficialWechatMessageRenderer.amountText("68.00")).isEqualTo("￥68.00");
        assertThat(OfficialWechatMessageRenderer.templateFieldValue("amount3", "orderAmount", "68.00")).isEqualTo("￥68.00");
        assertThat(OfficialWechatMessageRenderer.templateFieldValue("thing1", "orderAmount", "68.00")).isEqualTo("68.00");
        assertThat(OfficialWechatMessageRenderer.fieldValue("thing1", "第一行\n第二行\t")).isEqualTo("第一行 第二行");
        assertThat(OfficialWechatMessageRenderer.fieldValue("thing1", "123456789012345678901")).isEqualTo("12345678901234567890");
    }

    @Test
    void validatesTheActualTargetTypeWithoutTruncatingMoneyOrTelephoneNumbers() {
        assertThat(OfficialWechatMessageRenderer.templateFieldValue("thing1","productName","😀".repeat(21))).isEqualTo("😀".repeat(20));
        assertThat(OfficialWechatMessageRenderer.templateFieldValue("character_string2","orderNo","A".repeat(34))).isEqualTo("A".repeat(32));
        assertThat(OfficialWechatMessageRenderer.templateFieldValue("time3","refundProcessingAt","2026-11-08 14:03:02")).isEqualTo("2026-11-08 14:03:02");
        for (var example : java.util.List.of(
                java.util.List.of("amount2","refundProcessingAt","2026-01-01"),
                java.util.List.of("amount2","refundAmount","-"),
                java.util.List.of("amount2","orderAmount","9".repeat(21)),
                java.util.List.of("time3","refundProcessingAt","2026-02-30"),
                java.util.List.of("phone_number1","customerPhone","请联系微信"),
                java.util.List.of("phone_number1","orderAmount","12345678"),
                java.util.List.of("phone_number1","playerPhone","9".repeat(18)),
                java.util.List.of("character_string3","productName","测试中文"),
                java.util.List.of("content","message","text"),
                java.util.List.of("thing_bad","message","text"))) {
            assertThatThrownBy(()->OfficialWechatMessageRenderer.templateFieldValue(example.get(0),example.get(1),example.get(2)))
                    .isInstanceOf(OfficialWechatQueue.DeliveryError.class);
        }
    }

    @Test
    void templateLinkOnlyAcceptsHttpOrHttps() {
        assertThat(OfficialWechatMessageRenderer.templateUrl("https://jgs.kk520yy.com/order/1")).isEqualTo("https://jgs.kk520yy.com/order/1");
        assertThat(OfficialWechatMessageRenderer.templateUrl(" ")).isNull();
        assertThatThrownBy(() -> OfficialWechatMessageRenderer.templateUrl("javascript:alert(1)"))
                .hasMessage("TEMPLATE_CONFIG_INVALID");
        assertThatThrownBy(() -> OfficialWechatMessageRenderer.templateUrl("https://user:pass@example.com/path"))
                .hasMessage("TEMPLATE_CONFIG_INVALID");
    }

    @Test
    void sendPayloadUsesTheCurrentOfficialRequestShape() {
        JSONObject mini = JSONObject.parseObject("{\"appid\":\"wx1234567890\",\"pagepath\":\"pages/order/detail?id=1\"}");
        var payload = OfficialWechatMessageRenderer.messagePayload(
                "openid-1", "template-1", Map.of("thing1", Map.of("value", "新订单")),
                "https://jgs.kk520yy.com/order/1", mini, "cangshuo-queue-1");

        assertThat(payload).containsEntry("touser", "openid-1")
                .containsEntry("template_id", "template-1")
                .containsEntry("url", "https://jgs.kk520yy.com/order/1")
                .containsEntry("client_msg_id", "cangshuo-queue-1")
                .containsKey("miniprogram");
    }

}
