package com.delta.marketing.service;

import com.delta.common.exception.BusinessException;
import com.delta.common.tenant.TenantContext;
import com.delta.common.tenant.TenantRegistry;
import com.delta.common.tenant.TenantTaskDecorator;
import com.delta.marketing.dto.GrabRiskDto.EventType;
import jakarta.annotation.PreDestroy;
import org.aspectj.lang.annotation.AfterThrowing;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/** Observe the existing decision, not its inputs. No advice on order or financial writes. */
@Aspect
@Component
public class GrabRiskSidecar {
    private static final Logger LOG = LoggerFactory.getLogger(GrabRiskSidecar.class);
    private final GrabRiskEventWriter writer;
    private final TenantRegistry tenants;
    private final ThreadPoolExecutor worker;
    private final TenantTaskDecorator decorator = new TenantTaskDecorator();
    private final AtomicLong dropped = new AtomicLong();

    @Autowired
    public GrabRiskSidecar(GrabRiskEventWriter writer, TenantRegistry tenants) {
        this(writer, tenants, 256);
    }

    GrabRiskSidecar(GrabRiskEventWriter writer, TenantRegistry tenants, int capacity) {
        this.writer = writer;
        this.tenants = tenants;
        worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(capacity),
                task -> { Thread t = new Thread(task, "grab-risk-observer"); t.setDaemon(true); return t; },
                new ThreadPoolExecutor.AbortPolicy()); // Never CallerRuns; saturation cannot write on the request thread.
    }

    @AfterThrowing(pointcut="execution(* com.delta.common.security.service.VerificationService.verifyGrab(..)) && args(player,order,..)",
            throwing="denial", argNames="player,order,denial")
    public void verifyDenied(Long player, Long order, BusinessException denial) {
        observe(player, order, denial, EventType.CAPTCHA_REJECTED, EventType.VERIFY_RATE_LIMITED);
    }

    @AfterThrowing(pointcut="execution(* com.delta.common.security.service.VerificationService.grabCaptcha(..)) && args(player,order,..)",
            throwing="denial", argNames="player,order,denial")
    public void challengeDenied(Long player, Long order, BusinessException denial) {
        observe(player, order, denial, EventType.CHALLENGE_REJECTED, EventType.CHALLENGE_RATE_LIMITED);
    }

    private void observe(Long player, Long order, BusinessException denial, EventType invalid, EventType limited) {
        if (player == null || order == null || (denial.getCode() != 400 && denial.getCode() != 429)) return;
        try {
            if (tenants.isSharedEnabled()) TenantContext.requireId(); // No default tenant if context is lost.
            var occurred = GrabRiskEventWriter.now();
            var type = denial.getCode() == 429 ? limited : invalid;
            worker.execute(decorator.decorate(() -> {
                try { writer.record(player, order, type, occurred); }
                catch (RuntimeException unavailable) { drop(); }
            }));
        } catch (RuntimeException unavailable) {
            drop(); // Must never replace the verified service's original denial.
        }
    }

    private void drop() {
        long n = dropped.incrementAndGet();
        if ((n & (n - 1)) == 0) LOG.warn("Grab-risk observations not persisted: count={}", n);
    }

    long droppedCount() { return dropped.get(); }

    @PreDestroy
    public void close() { worker.shutdown(); }
}
