package com.delta.admin;

import com.delta.common.exception.BusinessException;
import com.delta.order.dto.CreateOrderRequest;
import com.delta.order.service.impl.OrderServiceImpl;
import com.delta.system.service.SysConfigService;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OrderPurchaseGateTest {
    private static OrderServiceImpl service(JdbcTemplate jdbc, SysConfigService configs) {
        return new OrderServiceImpl(
                mock(com.delta.order.service.OrderProgressService.class),
                jdbc,
                mock(com.delta.order.service.OrderPlayerService.class),
                mock(com.delta.product.service.ProductService.class),
                mock(com.delta.common.chat.service.ChatSessionService.class),
                mock(org.springframework.data.redis.core.StringRedisTemplate.class),
                mock(org.springframework.context.ApplicationEventPublisher.class),
                mock(com.delta.common.mapper.CrossModuleMapper.class),
                configs,
                mock(com.delta.common.security.service.VerificationService.class),
                mock(com.delta.order.service.OrderPricingService.class),
                mock(com.delta.order.service.CouponRedemptionService.class),
                mock(com.delta.product.service.ProductSkuService.class),
                mock(com.delta.common.order.SkuStock.class));
    }

    @Test
    void disabledPurchaseSwitchBlocksAllNewOrdersBeforeUserLookup() {
        SysConfigService configs = mock(SysConfigService.class);
        when(configs.getConfigValue("order.purchase_enabled", "true")).thenReturn("false");
        OrderServiceImpl service = service(mock(JdbcTemplate.class), configs);

        assertThatThrownBy(() -> service.createOrder(1L, new CreateOrderRequest()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("前台购买功能已暂停");
    }

    @Test
    void requiredIdentityPromptModeBlocksUnverifiedAndGuestUsersAndAllowsApprovedUsers() {
        SysConfigService configs = mock(SysConfigService.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(configs.getConfigValue("order.purchase_enabled", "true")).thenReturn("true");
        when(configs.getConfigValue("identity.prompt_mode", "OFF")).thenReturn("REQUIRED");
        when(jdbc.queryForList("SELECT id FROM `user` WHERE id=? AND deleted=0 AND status=1 FOR UPDATE", 1L))
                .thenReturn(List.of(Map.of("id", 1L)));
        when(jdbc.queryForList("SELECT status FROM identity_verification WHERE user_id=? LIMIT 1", 1L))
                .thenReturn(List.of())
                .thenReturn(List.of(Map.of("status", "PENDING")))
                .thenReturn(List.of())
                .thenReturn(List.of(Map.of("status", "APPROVED")));
        when(jdbc.queryForList("SELECT COALESCE(is_guest, 0) AS is_guest FROM `user` WHERE id=? LIMIT 1", 1L))
                .thenReturn(List.of(Map.of("is_guest", 0)))
                .thenReturn(List.of(Map.of("is_guest", 0)))
                .thenReturn(List.of(Map.of("is_guest", 1)));

        OrderServiceImpl service = service(jdbc, configs);
        CreateOrderRequest req = new CreateOrderRequest();
        req.setProductId(10L);
        assertThatThrownBy(() -> service.createOrder(1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请先完成实名认证后再下单");
        assertThatThrownBy(() -> service.createOrder(1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请先完成实名认证后再下单");
        assertThatThrownBy(() -> service.createOrder(1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("当前站点要求完成实名认证后方可下单");
        assertThatThrownBy(() -> service.createOrder(1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品不存在");
    }

    @Test
    void remindIdentityPromptModeDoesNotBlockOrderCreation() {
        SysConfigService configs = mock(SysConfigService.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(configs.getConfigValue("order.purchase_enabled", "true")).thenReturn("true");
        when(configs.getConfigValue("identity.prompt_mode", "OFF")).thenReturn("REMIND");
        when(jdbc.queryForList("SELECT id FROM `user` WHERE id=? AND deleted=0 AND status=1 FOR UPDATE", 1L))
                .thenReturn(List.of(Map.of("id", 1L)));

        OrderServiceImpl service = service(jdbc, configs);
        CreateOrderRequest req = new CreateOrderRequest();
        req.setProductId(10L);
        assertThatThrownBy(() -> service.createOrder(1L, req))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("商品不存在");
    }
}
