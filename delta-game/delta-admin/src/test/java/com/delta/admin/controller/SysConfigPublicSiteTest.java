package com.delta.admin.controller;

import com.delta.system.service.config.InstanceWebUrls;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.delta.system.controller.SysConfigController;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.SysConfigService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SysConfigPublicSiteTest {
    @BeforeAll static void initializeColumnsForTheMockedMapper() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), "public-site-test"), SysConfig.class);
    }

    private static SysConfigController controller(SysConfigService service) {
        return new SysConfigController(service);
    }

    private static SysConfig row(String key, String value) {
        SysConfig row = new SysConfig();
        row.setConfigKey(key);
        row.setConfigValue(value);
        return row;
    }

    @Test
    void h5PaymentStaysDisabledWhenItsDeploymentSettingIsAbsent() {
        SysConfigService service = mock(SysConfigService.class);
        when(service.list(ArgumentMatchers.<Wrapper<SysConfig>>any())).thenReturn(List.of());
        Map<String, String> site = controller(service).getSiteConfig().getData();
        assertThat(site).containsEntry("wx_pay_h5_enabled", "false")
                .containsEntry("order_purchase_enabled", "true")
                .containsEntry("order_contact_purchase_enabled", "false")
                .containsEntry("order_guest_checkout_enabled", "false")
                .containsEntry("player_directory_enabled", "true")
                .containsEntry("identity_prompt_mode", "OFF")
                .containsEntry("order_cooperation_enabled", "true")
                .containsEntry("coupon_issue_enabled", "false")
                .containsEntry("coupon_redeem_enabled", "true");
        assertThat(site).doesNotContainKeys("backend_version", "backend_build_id");
    }

    @Test void publicLinksIgnoreForeignSitesAndUseOnlyTheirOwnRolesRegisteredOrigin() {
        var configs = mock(SysConfigService.class);
        when(configs.currentWebUrls()).thenReturn(new InstanceWebUrls(List.of("staff.test", "shop.test")));
        when(configs.list(ArgumentMatchers.<Wrapper<SysConfig>>any())).thenReturn(List.of(
                row(InstanceWebUrls.CUSTOMER, "https://other-tenant.test"), row(InstanceWebUrls.STAFF, "https://unlisted.test"),
                row(InstanceWebUrls.STAFF_CALLBACK, "https://staff.test/h5/wechat-binding"),
                row(InstanceWebUrls.PAY_ORIGIN, "https://shop.test")));
        assertThat(controller(configs).getSiteConfig().getData()).containsEntry("customer_web_url", "https://shop.test")
                .containsEntry("staff_web_url", "https://staff.test").containsEntry("site.staff_web_url", "https://staff.test");
        verify(configs, never()).getConfigValue(anyString(), anyString());
    }

    @Test
    void exposesIndependentWechatPaymentSceneSwitchesWithoutSecrets() {
        SysConfigService service = mock(SysConfigService.class);
        when(service.list(ArgumentMatchers.<Wrapper<SysConfig>>any())).thenReturn(List.of(
                row("wx.pay.enabled", "true"), row("wx.pay.miniapp-enabled", "true"),
                row("wx.pay.h5-enabled", "false"), row("wx.pay.official-enabled", "true")));
        when(service.count(ArgumentMatchers.<Wrapper<SysConfig>>any())).thenReturn(3L);
        Map<String, String> site = controller(service).getSiteConfig().getData();
        assertThat(site).containsEntry("wx_pay_enabled", "true")
                .containsEntry("wx_pay_miniapp_enabled", "true")
                .containsEntry("wx_pay_h5_enabled", "false")
                .containsEntry("wx_pay_official_enabled", "true")
                .doesNotContainKeys("wx.pay.official-appid", "wx.pay.official-appsecret");
        verify(service, never()).getConfigValue(anyString(), anyString());
        verify(service, never()).getConfigValue(anyString());
    }
}
