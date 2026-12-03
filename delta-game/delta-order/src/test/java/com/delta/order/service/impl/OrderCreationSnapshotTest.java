package com.delta.order.service.impl;

import com.delta.common.chat.service.ChatSessionService;
import com.delta.common.exception.BusinessException;
import com.delta.common.mapper.CrossModuleMapper;
import com.delta.common.order.SkuStock;
import com.delta.common.security.service.VerificationService;
import com.delta.order.dto.CreateOrderRequest;
import com.delta.order.dto.OrderQuote;
import com.delta.order.entity.Order;
import com.delta.order.service.*;
import com.delta.product.entity.Product;
import com.delta.product.service.ProductService;
import com.delta.product.service.ProductSkuService;
import com.delta.system.service.SysConfigService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Characterize the aggregate at its first write; no database, balance or stock changes are necessary. */
class OrderCreationSnapshotTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final ProductService products = mock(ProductService.class);
    private final OrderPricingService pricing = mock(OrderPricingService.class);
    private final SysConfigService config = mock(SysConfigService.class);
    private final Product product = new Product();
    private final CreateOrderRequest request = new CreateOrderRequest();
    private final OrderQuote quote = new OrderQuote();
    private final OrderServiceImpl service = spy(new OrderServiceImpl(mock(OrderProgressService.class), jdbc,
            mock(OrderPlayerService.class), products, mock(ChatSessionService.class), mock(StringRedisTemplate.class),
            mock(ApplicationEventPublisher.class), mock(CrossModuleMapper.class), config, mock(VerificationService.class),
            pricing, mock(CouponRedemptionService.class), mock(ProductSkuService.class), mock(SkuStock.class)));

    @BeforeEach
    void checkout() {
        when(jdbc.queryForList("SELECT id FROM `user` WHERE id=? AND deleted=0 AND status=1 FOR UPDATE",1L))
                .thenReturn(List.of(Map.of("id",1L)));
        product.setId(7L);
        product.setName("fixture");
        product.setStatus(1);
        when(products.getById(7L)).thenReturn(product);
        request.setProductId(7L);
        request.setSpecInfo("request label");
        request.setAmount(new BigDecimal("12.3"));
        quote.setAmount(new BigDecimal("12.30"));
        quote.setBaseAmount(new BigDecimal("15.00"));
        quote.setCouponName("fixture coupon");
        quote.setCouponDiscountAmount(new BigDecimal("2.70"));
        when(pricing.quote(eq(7L),isNull(),isNull(),eq(1L),isNull(),any(),eq(true),isNull())).thenReturn(quote);
        when(config.getConfigValue("order.pay_deadline_minutes","30")).thenReturn("19");
        doReturn(false).when(service).save(any(Order.class));
    }

    private Order attemptedInsert() {
        assertThatThrownBy(() -> service.createOrder(1L,request))
                .isInstanceOf(IllegalStateException.class).hasMessage("订单保存失败");
        var capture = ArgumentCaptor.forClass(Order.class);
        verify(service).save(capture.capture());
        return capture.getValue();
    }

    @Test
    void capturedServerQuoteAndProductCommissionTakePrecedence() {
        product.setCommissionRate(new BigDecimal("0.23"));
        request.setSkuId(11L);
        request.setExtraFields(Map.of("key","value"));
        quote.setSkuId(11L);
        quote.setSkuName("server SKU");
        Order saved = attemptedInsert();
        assertThat(saved.getSpecInfo()).isEqualTo("\"server SKU\"");
        assertThat(saved.getExtraFields()).isEqualTo("{\"key\":\"value\"}");
        assertThat(saved.getAmount()).isEqualTo(new BigDecimal("12.30"));
        assertThat(saved.getBaseAmount()).isEqualByComparingTo("15.00");
        assertThat(saved.getCouponName()).isEqualTo("fixture coupon");
        assertThat(saved.getCouponDiscountAmount()).isEqualByComparingTo("2.70");
        assertThat(saved.getCommissionRate()).isEqualByComparingTo("0.23");
        assertThat(saved.getPayDeadline()).isEqualTo(saved.getCreatedAt().plusMinutes(19));
        assertThat(saved.getUpdatedAt()).isEqualTo(saved.getCreatedAt());
        assertThat(saved.getStatus()).isEqualTo("PENDING_PAYMENT");
        verify(config,never()).getConfigValue("settlement.commission_rate","0.1");
    }

    @Test
    void malformedDefaultCommissionRetainsTheFallbackAndNonSkuFormDefaults() {
        when(config.getConfigValue("settlement.commission_rate","0.1")).thenReturn("invalid");
        Order saved = attemptedInsert();
        assertThat(saved.getCommissionRate()).isEqualByComparingTo("0.1");
        assertThat(saved.getSpecInfo()).isEqualTo("\"request label\"");
        assertThat(saved.getGameAccount()).isEmpty();
        assertThat(saved.getRemark()).isEmpty();
        assertThat(saved.getContact()).isEmpty();
    }

    @Test
    void expiredFlashIntentCannotTurnIntoAnEqualPriceOrdinaryOrder() {
        request.setFlashActivityId(17L);
        assertThatThrownBy(() -> service.createOrder(1L, request))
                .isInstanceOfSatisfying(BusinessException.class, error -> {
                    assertThat(error.getCode()).isEqualTo(409);
                    assertThat(error.getMessage()).contains("秒杀活动已变化或结束");
                });
        verify(service,never()).save(any(Order.class));
    }

    @Test
    void malformedDeadlineDoesNotPersistADraft() {
        when(config.getConfigValue("order.pay_deadline_minutes","30")).thenReturn("invalid");
        assertThatThrownBy(() -> service.createOrder(1L, request)).isInstanceOf(NumberFormatException.class);
        verify(service,never()).save(any(Order.class));
    }
}
