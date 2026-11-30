package com.delta.admin.tenant;

import com.delta.common.tenant.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.file.*;
import static org.assertj.core.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "P2B_LEASE_PORT", matches = "[1-9][0-9]*")
class RedisScheduledLeaseTest {
    static final class Client implements AutoCloseable {
        final LettuceConnectionFactory connection;
        final StringRedisTemplate redis;
        final RedisScheduleLeaseStore store;
        Client() {
            connection = new LettuceConnectionFactory("127.0.0.1", Integer.parseInt(System.getenv("P2B_LEASE_PORT")));
            connection.afterPropertiesSet();
            redis = new StringRedisTemplate(connection);
            if (!"private-lease-fixture".equals(redis.opsForValue().get("p2b:test:fixture")))
                throw new IllegalStateException("not the dedicated schedule QA fixture");
            store = new RedisScheduleLeaseStore(redis);
        }
        public void close() { connection.destroy(); }
    }

    private final String ns = "qa-" + UUID.randomUUID();
    static TenantRegistry shared() {
        var p = new TenantProperties(); p.setEnabled(true);
        for (var id : List.of("alpha", "beta", "inactive")) {
            var t = new TenantProperties.Tenant(); t.setHosts(List.of(id + ".invalid"));
            t.setActive(!"inactive".equals(id)); p.getTenants().put(id, t);
        }
        return new TenantRegistry(p);
    }

    @Test void expiredOwnerCannotDeleteOrRenewSuccessor() throws Exception {
        try (var a = new Client(); var b = new Client()) {
            String key = "delta:schedule:" + ns + ":single:expiry";
            assertThat(a.store.acquire(key, "first", Duration.ofMillis(250))).isTrue();
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
            while (!b.store.acquire(key, "next", Duration.ofSeconds(15))) {
                assertThat(System.nanoTime()).isLessThan(end); Thread.sleep(30);
            }
            assertThat(a.store.renew(key, "first", Duration.ofDays(1))).isFalse();
            assertThat(a.store.release(key, "first")).isFalse();
            assertThat(a.redis.opsForValue().get(key)).isEqualTo("next");
            assertThat(a.redis.getExpire(key, TimeUnit.MILLISECONDS)).isBetween(1L, 15000L);
            assertThat(b.store.release(key, "next")).isTrue();
        }
    }

    // Start an independent application-side coordinator: separate JVM, connection and renewal executor.
    public static class Peer {
        public static void main(String[] args) {
            try (var b = new Client(); var jobs = new LeasedTenantJobs(shared(), b.store, e -> {}, args[0], 3000, 900000)) {
                List<String> ran = new ArrayList<>();
                jobs.run("matching", () -> ran.add(TenantContext.requireId()));
                if (!ran.equals(List.of("beta"))) throw new AssertionError(ran);
                ran.clear();
                jobs.run("other", () -> ran.add(TenantContext.requireId()));
                if (!(ran.size() == 2 && Set.copyOf(ran).equals(Set.of("alpha", "beta"))) || TenantContext.currentIdOrNull() != null) throw new AssertionError(ran);
            }
        }
    }

    @Test void independentJvmSkipsOnlyHeldPairEvenAfterMultipleLeaseWindows(@org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        var entered = new CountDownLatch(1); var done = new CountDownLatch(1);
        var states = new CopyOnWriteArrayList<Object>();
        try (var a = new Client(); var jobs = new LeasedTenantJobs(shared(), a.store, states::add, ns, 1500, 900000)) {
            var first = pool.submit(() -> jobs.run("matching", () -> {
                if (TenantContext.requireId().equals("alpha")) {
                    entered.countDown();
                    if (!done.await(60, TimeUnit.SECONDS)) throw new AssertionError("peer timeout");
                    LeasedTenantJobs.checkpoint();
                }
            }));
            try {
                assertThat(entered.await(8, TimeUnit.SECONDS)).isTrue();
                Thread.sleep(3300);
                var cp = System.getProperty("surefire.test.class.path", System.getProperty("java.class.path"));
                var args = tmp.resolve("peer.args");
                Files.writeString(args, "-cp\n\"" + cp.replace("\\","/") + "\"\n" + Peer.class.getName() + "\n" + ns);
                var peer = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "@" + args)
                        .redirectErrorStream(true).redirectOutput(tmp.resolve("peer.log").toFile()).start();
                try {
                    assertThat(peer.waitFor(45, TimeUnit.SECONDS)).isTrue();
                    assertThat(peer.exitValue()).as("independent lease client").isZero();
                } finally { if (peer.isAlive()) peer.destroyForcibly(); }
            } finally { done.countDown(); }
            first.get(8, TimeUnit.SECONDS);
            assertThat(states).containsOnly(new BackgroundJobOutcome("matching","completed")).hasSize(2);
            assertThat(a.redis.hasKey("delta:schedule:" + ns + ":tenant:alpha:matching")).isFalse();
            assertThat(pool.submit(TenantContext::currentIdOrNull).get()).isNull();
        } finally { done.countDown(); pool.shutdownNow(); }
    }

    @Test void orderlyShutdownRejectsAdmissionButRenewsTheInflightUnitUntilItReturns() {
        var states = new CopyOnWriteArrayList<Object>();
        var entered = new AtomicInteger();
        try (var a = new Client(); var b = new Client(); var jobs = new LeasedTenantJobs(new TenantRegistry(new TenantProperties()),
                a.store, states::add, ns, 1200, 900000)) {
            jobs.run("drain", () -> {
                jobs.close();
                CompletableFuture.runAsync(() -> jobs.run("later", entered::incrementAndGet)).get(4, TimeUnit.SECONDS);
                Thread.sleep(3000);
                assertThat(b.store.acquire("delta:schedule:"+ns+":single:drain","other",Duration.ofSeconds(3))).isFalse();
                LeasedTenantJobs.checkpoint();
                entered.incrementAndGet();
            });
            assertThat(entered).hasValue(0);
            assertThat(b.redis.hasKey("delta:schedule:"+ns+":single:drain")).isFalse();
            assertThat(states).contains(new BackgroundJobOutcome("later","stopping"),new BackgroundJobOutcome("drain","failed"));
        }
    }

    @Test void overBudgetKeepsLeaseUntilActiveUnitFinishesButStartsNoNextUnit() throws Exception {
        var states = new CopyOnWriteArrayList<Object>();
        var advanced = new AtomicInteger();
        try (var a = new Client(); var b = new Client(); var jobs = new LeasedTenantJobs(new TenantRegistry(new TenantProperties()),
                a.store, states::add, ns, 1200, 1500)) {
            String key = "delta:schedule:" + ns + ":single:budget";
            jobs.run("budget", () -> {
                Thread.sleep(3200);
                assertThat(b.store.acquire(key,"other",Duration.ofSeconds(10))).isFalse();
                LeasedTenantJobs.checkpoint();
                advanced.incrementAndGet();
            });
            assertThat(advanced).hasValue(0);
            assertThat(states).contains(new BackgroundJobOutcome("budget","budget_exhausted"), new BackgroundJobOutcome("budget","failed"));
            assertThat(b.redis.hasKey(key)).isFalse();
        }
    }

    @Test void disconnectedOwnerStopsBeforeNextUnitAndNeverReleasesSuccessor() throws Exception {
        var signals = new CopyOnWriteArrayList<Object>();
        var lost = new CountDownLatch(1); var progressed = new AtomicInteger();
        try (var a = new Client(); var b = new Client(); var jobs = new LeasedTenantJobs(new TenantRegistry(new TenantProperties()),
                a.store, e -> { signals.add(e); if (((BackgroundJobOutcome)e).outcome().equals("lease_lost")) lost.countDown(); }, ns, 1000, 900000)) {
            String key = "delta:schedule:" + ns + ":single:outage";
            jobs.run("outage", () -> {
                a.connection.stop();
                assertThat(lost.await(6, TimeUnit.SECONDS)).isTrue();
                long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(6);
                while (!b.store.acquire(key,"successor",Duration.ofSeconds(15))) {
                    assertThat(System.nanoTime()).isLessThan(end); Thread.sleep(40);
                }
                LeasedTenantJobs.checkpoint();
                progressed.incrementAndGet();
            });
            jobs.run("outage", progressed::incrementAndGet);
            assertThat(progressed).hasValue(0);
            assertThat(signals).contains(new BackgroundJobOutcome("outage","lease_lost"),
                    new BackgroundJobOutcome("outage","failed"), new BackgroundJobOutcome("outage","release_error"),
                    new BackgroundJobOutcome("outage","acquire_error")).doesNotContain(new BackgroundJobOutcome("outage","completed"));
            assertThat(b.redis.opsForValue().get(key)).isEqualTo("successor");
            assertThat(b.store.release(key,"successor")).isTrue();
            assertThat(TenantContext.currentIdOrNull()).isNull();
        }
    }
}
