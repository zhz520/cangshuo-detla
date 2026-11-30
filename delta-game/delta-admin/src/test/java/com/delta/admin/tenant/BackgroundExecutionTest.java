package com.delta.admin.tenant;

import com.delta.admin.runtime.BackgroundJobMeters;
import com.delta.common.config.AsyncConfig;
import com.delta.common.tenant.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class BackgroundExecutionTest {
    @Test void failedTenantIsCountedReleasedAndDoesNotBlockOtherTenants() {
        List<String> ran = new ArrayList<>();
        var store = mock(ScheduleLeaseStore.class, invocation -> true);
        var meters = new SimpleMeterRegistry();
        try (var jobs = new LeasedTenantJobs(RedisScheduledLeaseTest.shared(), store,
                     e -> new BackgroundJobMeters(meters).record((BackgroundJobOutcome)e), "qa", 30000, 900000)) {
            jobs.run("cleanup", () -> {
                ran.add(TenantContext.requireId());
                if (TenantContext.requireId().equals("alpha")) throw new IllegalArgumentException("fixture");
            });
            assertThat(ran).containsExactlyInAnyOrder("alpha","beta");
            assertThat(meters.get("delta.background.jobs").tags("job","cleanup","outcome","failed").counter().count()).isEqualTo(1);
            assertThat(meters.get("delta.background.jobs").tag("outcome","completed").counter().count()).isEqualTo(1);
            verify(store).release(eq("delta:schedule:qa:tenant:alpha:cleanup"), anyString());
            verify(store).release(eq("delta:schedule:qa:tenant:beta:cleanup"), anyString());
            assertThat(TenantContext.currentIdOrNull()).isNull();
            TenantContext.runAs("alpha", () -> assertThatThrownBy(() -> jobs.run("cleanup", () -> {})).isInstanceOf(IllegalStateException.class));
        } finally { meters.close(); }
    }

    @Test void eventContinuationsAreNotCoalescedAndWorkerIsCleanAfterFailure() throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        var work = new TenantTaskDecorator(); List<String> seen = new CopyOnWriteArrayList<>();
        try {
            pool.submit(() -> TenantContext.open("stale")).get();
            for (var tenant : List.of("alpha","alpha","beta")) {
                var event = TenantContext.callAs(tenant, () -> work.decorate(() -> {
                    seen.add(TenantContext.requireId()); throw new IllegalArgumentException("event failed");
                }));
                assertThatThrownBy(() -> pool.submit(event).get()).hasRootCauseMessage("event failed");
                assertThat(pool.submit(TenantContext::currentIdOrNull).get()).isNull();
            }
            assertThat(seen).containsExactly("alpha","alpha","beta");
            TenantContext.runAs("alpha", () -> {
                assertThatThrownBy(work.decorate(() -> { throw new IllegalArgumentException("inline"); })::run)
                        .isInstanceOf(IllegalArgumentException.class);
                assertThat(TenantContext.requireId()).isEqualTo("alpha");
            });
        } finally { pool.shutdownNow(); }
    }

    public static class Probe {
        final ConcurrentLinkedQueue<String> delivered = new ConcurrentLinkedQueue<>();
        @org.springframework.scheduling.annotation.Async public void receive() {
            delivered.add(TenantContext.requireId());
            throw new IllegalStateException("synthetic event failure");
        }
        public Collection<String> observed() { return delivered; }
    }

    @Test void springAsyncReportsVoidFailureForEachEventWithoutTenantMutex() throws Exception {
        var reports = new LinkedBlockingQueue<BackgroundJobOutcome>();
        try (var ctx = new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            ctx.register(AsyncConfig.class, Probe.class);
            ctx.addApplicationListener(e -> {
                if (e instanceof org.springframework.context.PayloadApplicationEvent<?> p
                        && p.getPayload() instanceof BackgroundJobOutcome result) reports.add(result);
            });
            ctx.refresh();
            var probe = ctx.getBean(Probe.class);
            for (String tenant : List.of("alpha", "alpha", "beta")) TenantContext.runAs(tenant, probe::receive);
            for (int i = 0; i < 3; i++) assertThat(reports.poll(6, TimeUnit.SECONDS))
                    .isEqualTo(new BackgroundJobOutcome("Probe.receive", "async_failed"));
            assertThat(probe.observed()).containsExactlyInAnyOrder("alpha","alpha","beta");
            assertThat(TenantContext.currentIdOrNull()).isNull();
        }
    }

    @Test void systemSweepUsesEachLocalSocketsTenantAndContinuesAfterOneFails() throws Exception {
        var tokens = mock(com.delta.common.security.service.TokenService.class);
        var sockets = new com.delta.common.chat.handler.ChatWebSocketHandler(
                new com.delta.common.websocket.manager.WebSocketSessionManager(),
                mock(com.delta.common.chat.service.ChatServiceImpl.class),tokens,mock(com.delta.common.security.service.RateLimitService.class));
        var props = new TenantProperties(); props.setEnabled(true);
        org.springframework.test.util.ReflectionTestUtils.setField(sockets,"tenantProperties",props);
        var failed = new ArrayList<Object>();
        org.springframework.context.ApplicationEventPublisher outcomes = failed::add;
        org.springframework.test.util.ReflectionTestUtils.setField(sockets,"scheduleOutcomes",outcomes);
        var peers = new HashMap<String,org.springframework.web.socket.WebSocketSession>();
        for (String id : List.of("alpha","beta")) {
            var peer = mock(org.springframework.web.socket.WebSocketSession.class); peers.put(id,peer);
            when(peer.getId()).thenReturn(id); when(peer.isOpen()).thenReturn(true);
            when(peer.getAttributes()).thenReturn(Map.of("tenantId",id,"authenticatedToken","fixture-"+id));
            sockets.afterConnectionEstablished(peer);
            when(tokens.authenticate("fixture-"+id)).thenAnswer(i -> {
                assertThat(TenantContext.requireId()).isEqualTo(id);
                assertThat(org.slf4j.MDC.get("role")).isEqualTo("SYSTEM");
                if (id.equals("alpha")) throw new IllegalStateException("fixture");
                return Map.of("userId",2L);
            });
        }
        sockets.closeStaleUnauthenticated();
        verify(tokens).authenticate("fixture-alpha"); verify(tokens).authenticate("fixture-beta");
        verify(peers.get("alpha")).close(); verify(peers.get("beta"),never()).close();
        assertThat(failed).containsExactly(new BackgroundJobOutcome("websocket-session-sweep","session_failed"));
        assertThat(TenantContext.currentIdOrNull()).isNull();
        TenantContext.runAs("alpha", () -> assertThatThrownBy(sockets::closeStaleUnauthenticated).isInstanceOf(IllegalStateException.class));
    }

    @Test void rejectionAfterShutdownIsVisibleToPublisher() {
        var pool = (ThreadPoolTaskExecutor)new AsyncConfig().asyncExecutor();
        pool.shutdown();
        assertThatThrownBy(() -> pool.execute(() -> fail("executor closed"))).isInstanceOf(RejectedExecutionException.class);
    }
}
