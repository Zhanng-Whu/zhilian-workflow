package com.ainodes.modules.scheduling.engine;

import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class RedisNodeLockService {
    private static final DefaultRedisScript<Long> RENEW = new DefaultRedisScript<>(
        "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('pexpire', KEYS[1], ARGV[2]) else return 0 end",
        Long.class);
    private static final DefaultRedisScript<Long> UNLOCK = new DefaultRedisScript<>(
        "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
        Long.class);

    private final StringRedisTemplate redis;
    private final ScheduledExecutorService renewer = Executors.newScheduledThreadPool(2, runnable -> {
        Thread thread = new Thread(runnable, "redis-node-lock-renewer");
        thread.setDaemon(true);
        return thread;
    });

    @Value("${execution.lock-lease-seconds:90}") private int leaseSeconds;

    public RedisNodeLockService(StringRedisTemplate redis) { this.redis = redis; }

    public Lease tryAcquire(String nodeId) {
        String key = "cowoker:workspace:" + com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId() + ":lock:node:" + nodeId;
        String token = UUID.randomUUID().toString();
        Duration ttl = Duration.ofSeconds(Math.max(15, leaseSeconds));
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, token, ttl))) return null;

        AtomicBoolean valid = new AtomicBoolean(true);
        long period = Math.max(5, ttl.toSeconds() / 3);
        ScheduledFuture<?> renewal = renewer.scheduleAtFixedRate(() -> {
            try {
                Long renewed = redis.execute(RENEW, List.of(key), token, String.valueOf(ttl.toMillis()));
                if (!Long.valueOf(1).equals(renewed)) valid.set(false);
            } catch (Exception e) {
                valid.set(false);
            }
        }, period, period, TimeUnit.SECONDS);
        return new Lease(key, token, valid, renewal);
    }

    @PreDestroy
    void shutdown() { renewer.shutdownNow(); }

    public final class Lease implements AutoCloseable {
        private final String key;
        private final String token;
        private final AtomicBoolean valid;
        private final ScheduledFuture<?> renewal;

        private Lease(String key, String token, AtomicBoolean valid, ScheduledFuture<?> renewal) {
            this.key = key;
            this.token = token;
            this.valid = valid;
            this.renewal = renewal;
        }

        public boolean isValid() { return valid.get(); }

        public void invalidate() {
            valid.set(false);
            renewal.cancel(false);
        }

        @Override public void close() {
            invalidate();
            try { redis.execute(UNLOCK, List.of(key), token); }
            catch (Exception ignored) { }
        }
    }
}
