package com.delta.marketing.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.security.service.RateLimitService;
import com.delta.common.security.service.VerificationService;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRegistry;
import com.delta.marketing.dto.GrabRiskDto.EventType;
import org.junit.jupiter.api.*;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class GrabRiskSidecarTest {
    private final GrabRiskEventWriter writer = mock(GrabRiskEventWriter.class);
    private final TenantRegistry tenants = mock(TenantRegistry.class);
    private final RateLimitService limits = mock(RateLimitService.class);
    private final GrabRiskSidecar observer = new GrabRiskSidecar(writer,tenants,1);
    private final org.springframework.data.redis.core.StringRedisTemplate redis = mock(org.springframework.data.redis.core.StringRedisTemplate.class);
    private final VerificationService verification;
    private final String device = "test-device-123456";
    private final String address = "127.0.0.1";

    GrabRiskSidecarTest() {
        // Real existing guard methods and both production AOP pointcuts; no order, Redis or network fixture.
        var target = new VerificationService(redis,limits,null);
        org.springframework.test.util.ReflectionTestUtils.setField(target,"secret","fixture-only");
        var proxy = new AspectJProxyFactory(target);
        proxy.addAspect(observer);
        verification = proxy.getProxy();
    }

    @AfterEach void stop() { observer.close(); TenantContext.clear(); }

    @Test void bothRateLimitsOnEachPathPreserveExactOriginalDenial() throws Exception {
        var seen = new LinkedBlockingQueue<EventType>();
        doAnswer(call -> { seen.add(call.getArgument(2)); return null; })
                .when(writer).record(eq(41L),eq(42L),any(),any());
        for (String key : new String[]{"grab-captcha-ip:"+address,"grab-captcha-player:41",
                "grab-verify-player:41","grab-verify-ip:"+address}) {
            var denial = new BusinessException(429,"fixture limit");
            doThrow(denial).when(limits).check(eq(key),anyInt(),anyInt());
            boolean challenge = key.startsWith("grab-captcha");
            assertThatThrownBy(() -> {
                if (challenge) verification.grabCaptcha(41L,42L,device,null,address,60,3,5);
                else verification.verifyGrab(41L,42L,device,null,null,null,address);
            }).isSameAs(denial);
            assertThat(seen.poll(3,TimeUnit.SECONDS)).isEqualTo(challenge ? EventType.CHALLENGE_RATE_LIMITED : EventType.VERIFY_RATE_LIMITED);
            reset(limits);
        }
    }

    @Test void failedOneTimeCodeAndInvalidChallengeDeviceAreObservedWithoutChangingTheDenial() throws Exception {
        when(redis.opsForHash()).thenReturn(mock(org.springframework.data.redis.core.HashOperations.class));
        // Unconsumed/mismatched one-time code: Redis mock returns null; keep original denial and metrics.
        var seen = new LinkedBlockingQueue<EventType>();
        doAnswer(call -> { seen.add(call.getArgument(2)); return null; }).when(writer).record(eq(41L),eq(42L),any(),any());
        assertThatThrownBy(() -> verification.verifyGrab(41L,42L,device,"fixture-agent",
                "00000000-0000-0000-0000-000000000001","123456",address))
                .isInstanceOf(BusinessException.class).hasMessage("验证码错误或已过期，请刷新后重试");
        assertThat(seen.poll(3,TimeUnit.SECONDS)).isEqualTo(EventType.CAPTCHA_REJECTED);
        assertThatThrownBy(() -> verification.grabCaptcha(41L,42L,null,null,address,60,3,5))
                .isInstanceOf(BusinessException.class).hasMessage("请刷新页面后重试验证");
        assertThat(seen.poll(3,TimeUnit.SECONDS)).isEqualTo(EventType.CHALLENGE_REJECTED);
    }

    @Test void blockedWriterAndFullQueueNeverBorrowRequestThreadOrLeakTenants() throws Exception {
        when(tenants.isSharedEnabled()).thenReturn(true);
        var release = new CountDownLatch(1);
        var seen = new LinkedBlockingQueue<String>();
        var calls = new AtomicInteger();
        Thread request = Thread.currentThread();
        doAnswer(call -> {
            assertThat(Thread.currentThread()).isNotSameAs(request);
            seen.add(TenantContext.requireId());
            if (calls.incrementAndGet() == 1) { release.await(5,TimeUnit.SECONDS); throw new IllegalStateException("fixture write failure"); }
            return null;
        }).when(writer).record(eq(41L),eq(42L),eq(EventType.CAPTCHA_REJECTED),any());
        Runnable reject = () -> assertThatThrownBy(() -> verification.verifyGrab(41L,42L,device,null,null,null,address))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getCode()).isEqualTo(400))
                .hasMessage("验证码错误或已过期");
        try {
            reject.run(); // shared mode without context -> drop, never fall back to a default database
            assertThat(observer.droppedCount()).isOne();
            TenantContext.runAs("fixture-a", reject);
            assertThat(seen.poll(3,TimeUnit.SECONDS)).isEqualTo("fixture-a");
            TenantContext.runAs("fixture-b", reject); // fills the one available slot
            TenantContext.runAs("fixture-c", reject); // saturation still yields original 400
            assertThat(observer.droppedCount()).isEqualTo(2);
        } finally { release.countDown(); }
        assertThat(seen.poll(3,TimeUnit.SECONDS)).isEqualTo("fixture-b");
        assertThat(observer.droppedCount()).isEqualTo(3);
        assertThat(TenantContext.currentIdOrNull()).isNull();
    }
}
