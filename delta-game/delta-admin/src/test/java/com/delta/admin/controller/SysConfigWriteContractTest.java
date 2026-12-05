package com.delta.admin.controller;

import com.delta.system.service.config.InstanceWebUrls;
import com.delta.common.exception.BusinessException;
import com.delta.common.redis.service.RedisService;
import com.delta.system.controller.SysConfigController;
import com.delta.system.entity.SysConfig;
import com.delta.system.service.RewardGrabRulesService;
import com.delta.system.service.impl.SysConfigServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;

import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SysConfigWriteContractTest {
    @org.junit.jupiter.api.BeforeAll
    static void registerIsolatedMapperMetadata() {
        // Mockito does not start a SqlSessionFactory. Do not depend on another test initializing the lambda cache.
        com.baomidou.mybatisplus.core.metadata.TableInfoHelper.initTableInfo(
                new org.apache.ibatis.builder.MapperBuilderAssistant(new com.baomidou.mybatisplus.core.MybatisConfiguration(),
                        "sysConfigWriteContract"), SysConfig.class);
    }

    private final SysConfigServiceImpl store = spy(new SysConfigServiceImpl(mock(RedisService.class), new ObjectMapper(),
            java.util.Optional.of(() -> new InstanceWebUrls(List.of("staff.invalid")))));
    private final org.springframework.mock.web.MockHttpServletResponse response = new org.springframework.mock.web.MockHttpServletResponse();
    private final SysConfigController api = new SysConfigController(store);

    private SysConfig row(long id, String key, String value) {
        SysConfig row = new SysConfig();
        row.setId(id);
        row.setConfigKey(key);
        row.setConfigValue(value);
        return row;
    }

    private void stored(long id, String key, String value) {
        doReturn(row(id, key, value)).when(store).getById(id);
        doReturn(true).when(store).updateById(any(SysConfig.class));
    }

    @ParameterizedTest
    @CsvSource({
            "settlement.cs_rate,1.001,400", "settlement.hold_hours,721,400",
            "withdraw.min_amount,0.001,400", "order.max_active_per_player,0,400",
            "marketing.invite.reward_amount,0,400", "risk.freeze_threshold,101,400",
            "auth.age_confirmation.enabled,yes,400", "auth.primary_method,SMS,400",
            "site.staff_web_url,https://staff.invalid/path,400",
            "site.customer_web_url,http://customer.invalid,400",
            "wx.pay.official-return-origin,https://pay.invalid/?q=1,400",
            "customer_service.external_url,http://contact.invalid,400",
            "wx.pay.api-v3-key,short-fixture,400",
            "email.notifications.enabled,true,409", "sms.notification.templates.user,{},409",
            "identity.auto.enabled,false,409"
    })
    void validatesStoredKeyRatherThanSubmittedKey(String key, String value, int code) {
        stored(7, key, "");
        assertThatThrownBy(() -> store.updateAdminSetting(row(7, key, value)))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(code));
        verify(store, never()).updateById(any(SysConfig.class));
    }

    @Test void writesOnlyNormalizedValueAndCanonicalId() {
        stored(7, "site.staff_web_url", "");
        var submitted = row(7, "site.staff_web_url", "  https://staff.invalid/  ");
        submitted.setConfigName("not writable");
        assertThat(api.update(submitted, response).getCode()).isEqualTo(200);
        var patch = ArgumentCaptor.forClass(SysConfig.class);
        verify(store).updateById(patch.capture());
        assertThat(patch.getValue().getId()).isEqualTo(7L);
        assertThat(patch.getValue().getConfigValue()).isEqualTo("https://staff.invalid");
        assertThat(patch.getValue().getConfigName()).isNull();
        assertThat(patch.getValue().getConfigKey()).isNull();
    }

    @Test void wildcardAppliesToConfiguredSubdomainsOnlyAndNeverMakesRequestMetadataAuthoritative() {
        var rules = new InstanceWebUrls(List.of("*.shop.test", "staff.test"));
        assertThat(rules.forSave(InstanceWebUrls.CUSTOMER_CALLBACK, "https://A.shop.test/manual/bind"))
                .isEqualTo("https://a.shop.test/manual/bind");
        for (String url : List.of("https://shop.test", "https://other-shop.test", "https://staff.test:0",
                "https://staff.test@foreign.test/","https://a.shop.test/bind?target=1","https://staff.test/#page","http://staff.test")) {
            assertThatThrownBy(() -> rules.forSave(InstanceWebUrls.CUSTOMER_CALLBACK, url))
                    .isInstanceOf(InstanceWebUrls.InvalidUrl.class).hasMessageContaining("*.shop.test、staff.test");
        }
        assertThat(rules.requestOrigin("unknown.shop.test")).isNull();
        assertThat(rules.requestOrigin("STAFF.TEST")).isEqualTo("https://staff.test");
        assertThat(InstanceWebUrls.NONE.forSave(InstanceWebUrls.STAFF, " ")).isEmpty();
    }

    @Test void missingRowsFailAndMaskedEmptyOrDedicatedUpdatesDoNotWrite() {
        doReturn(null).when(store).getById(7L);
        assertThatThrownBy(() -> api.update(row(7, "other", ""), response)).isInstanceOfSatisfying(
                BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(404));
        stored(7, "wechat.official.app_secret", "fixture-internal");
        for (String v : new String[] {null, "", "   ", "********"}) {
            assertThat(api.update(row(7, "wechat.official.app_secret", v), response).getCode()).isEqualTo(200);
        }
        stored(7, RewardGrabRulesService.KEY, "");
        assertThatThrownBy(() -> api.update(row(7, RewardGrabRulesService.KEY, "opaque"), response)).isInstanceOf(BusinessException.class);
        verify(store, never()).updateById(any(SysConfig.class));
    }

    @Test void mismatchedKeysAndDedicatedOrUnknownSettingsCannotBeWritten() {
        for (String key : List.of("wechat.official.templates.user","player.directory.layout","opaque.credential","email.notifications.password","theme.active_id")) {
            stored(7, key, "");
            assertThatThrownBy(() -> api.update(row(7, key, "changed"), response)).isInstanceOf(BusinessException.class);
        }
        stored(7, "wechat.official.app_secret", "");
        assertThatThrownBy(() -> api.update(row(7, "site_name", "new brand"), response)).isInstanceOf(BusinessException.class);
        verify(store, never()).updateById(any(SysConfig.class));
    }

    @Test void batchLimitsAndCombinedLoginValidationPrecedeAnyUpdate() {
        assertThat(api.batchUpdate(null, response).getCode()).isEqualTo(400);
        assertThat(api.batchUpdate(Collections.nCopies(201, row(7, "x", "a")), response).getCode()).isEqualTo(400);
        stored(7, "auth.phone.enabled", "true");
        doReturn(List.of(row(7, "auth.phone.enabled", "true"), row(8, "auth.password.enabled", "false"))).when(store).list(org.mockito.ArgumentMatchers.<com.baomidou.mybatisplus.core.conditions.Wrapper<SysConfig>>any());
        assertThatThrownBy(() -> api.batchUpdate(List.of(row(7, "ignored", "false")), response)).isInstanceOfSatisfying(
                BusinessException.class, e -> assertThat(e.getMessage()).contains("至少保留一种"));
        verify(store, never()).updateById(any(SysConfig.class));
    }

    @Test void maskedCredentialReusesStoredValueForCombinedWechatReadiness() {
        stored(9, "wechat.official.app_secret", "fixture-internal");
        doReturn("fixture-internal").when(store).getConfigValue("wechat.official.app_secret", "");
        doReturn(List.of(row(7, "auth.phone.enabled", "false"), row(8, "auth.password.enabled", "false"),
                row(10, "auth.wechat.enabled", "true"), row(11, "wechat.official.app_id", "fixture-app"))).when(store).list(org.mockito.ArgumentMatchers.<com.baomidou.mybatisplus.core.conditions.Wrapper<SysConfig>>any());
        assertThat(api.batchUpdate(List.of(row(9, "wechat.official.app_secret", "********")), response).getCode()).isEqualTo(200);
        verify(store, never()).updateById(any(SysConfig.class));
    }
}
