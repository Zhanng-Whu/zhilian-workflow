package com.ainodes.platform.web;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.function.LongSupplier;

/** General API limiter only. Authentication quotas remain fail-closed in AuthAttemptFilter. */
@Component
public class RequestRateLimiter {
    public enum Decision { ALLOW, LIMITED, UNAVAILABLE }
    private static final Logger log = LoggerFactory.getLogger(RequestRateLimiter.class);
    private static final DefaultRedisScript<Long> INCREMENT = new DefaultRedisScript<>("""
        local n = redis.call('INCR', KEYS[1])
        if n == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end
        return n
        """, Long.class);
    private final Function<String, Long> remote;
    private final LongSupplier clock;
    private final BoundedRateWindow local;
    private final ThreadPoolExecutor workers;
    private final long budgetMs, cooldownMs;
    private boolean open, probing;
    private long retryAt, epoch;
    private record Permit(long epoch, boolean probe) {}

    @Autowired
    public RequestRateLimiter(StringRedisTemplate redis,
            @Value("${rate-limit.redis-budget-ms:200}") long budgetMs,
            @Value("${rate-limit.retry-after-ms:5000}") long cooldownMs,
            @Value("${rate-limit.max-local-keys:10000}") int keys,
            @Value("${rate-limit.max-redis-requests:8}") int parallelism) {
        this(key -> redis.execute(INCREMENT, List.of(key), "60"),
            () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()), budgetMs, cooldownMs, keys, parallelism);
    }

    RequestRateLimiter(Function<String, Long> remote, LongSupplier clock, long budgetMs, long cooldownMs, int keys, int parallelism) {
        if (budgetMs < 10 || budgetMs > 1000 || cooldownMs < budgetMs || keys < 1 || parallelism < 1 || parallelism > 64)
            throw new IllegalArgumentException("Invalid request limiter bounds");
        this.remote = remote; this.clock = clock; this.budgetMs = budgetMs; this.cooldownMs = cooldownMs;
        this.local = new BoundedRateWindow(keys, clock);
        workers = new ThreadPoolExecutor(parallelism, parallelism, 0, TimeUnit.MILLISECONDS,
            new SynchronousQueue<>(), action -> { Thread t = new Thread(action, "request-rate-limit"); t.setDaemon(true); return t; },
            new ThreadPoolExecutor.AbortPolicy());
    }

    public Decision check(String key, int limit) {
        if (workers.isShutdown()) return Decision.UNAVAILABLE;
        // Count every attempt, including healthy Redis periods. An outage cannot
        // reset the local allowance or evict a counter by rotating route IDs.
        var counted = local.take(key, Math.max(1, limit));
        if (counted == BoundedRateWindow.Result.LIMITED) return Decision.LIMITED;
        if (counted == BoundedRateWindow.Result.FULL) return Decision.UNAVAILABLE;
        Permit permit = permit();
        if (permit == null) return Decision.ALLOW;
        Future<Long> result;
        try { result = workers.submit(() -> remote.apply(key)); }
        catch (RejectedExecutionException full) {
            // Saturation while healthy is not permission to bypass the shared
            // quota. A failed recovery probe may continue existing local fallback.
            if (permit.probe()) { failed(permit); return Decision.ALLOW; }
            return Decision.UNAVAILABLE;
        }
        try {
            Long count = result.get(budgetMs, TimeUnit.MILLISECONDS);
            if (workers.isShutdown()) return Decision.UNAVAILABLE;
            if (count == null || count < 1) throw new ExecutionException(new IllegalStateException("Missing counter"));
            recovered(permit);
            return count > Math.max(1, limit) ? Decision.LIMITED : Decision.ALLOW;
        } catch (InterruptedException interrupted) {
            result.cancel(true); releaseProbe(permit); Thread.currentThread().interrupt(); return Decision.UNAVAILABLE;
        } catch (ExecutionException | TimeoutException unavailable) {
            result.cancel(true);
            if (workers.isShutdown()) return Decision.UNAVAILABLE;
            failed(permit); return Decision.ALLOW;
        }
    }

    private synchronized Permit permit() {
        if (open) {
            if (clock.getAsLong() < retryAt || probing) return null;
            probing = true; return new Permit(epoch, true);
        }
        return new Permit(epoch, false);
    }
    private synchronized void failed(Permit permit) {
        if (epoch != permit.epoch()) return;
        if (!open) log.warn("General API shared limiter unavailable; bounded local counters active");
        open = true; probing = false; epoch++; retryAt = clock.getAsLong() + cooldownMs;
    }
    private synchronized void recovered(Permit permit) {
        if (permit.probe() && epoch == permit.epoch()) {
            open = false; probing = false;
            log.info("General API shared limiter recovered");
        }
    }
    private synchronized void releaseProbe(Permit permit) {
        if (permit.probe() && epoch == permit.epoch()) probing = false;
    }
    @PreDestroy public void stop() { workers.shutdownNow(); }
}
