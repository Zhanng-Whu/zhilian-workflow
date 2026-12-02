package com.ainodes.platform.realtime;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/** Best-effort UI invalidations, separate from the durable execution outbox.
 * Never wait for a broker or run rejected work on a committing HTTP thread.
 * Clients recover missed events by scoped reads on polling/reconnect.
 */
@Component
public class RealtimeDelivery {
    private static final Logger log = LoggerFactory.getLogger(RealtimeDelivery.class);
    private final StringRedisTemplate redis;
    private final SimpMessagingTemplate messaging;
    private final ObjectMapper mapper;
    private final String channel;
    private final AtomicLong nextWarningAt = new AtomicLong();
    private final AtomicLong degradedEvents = new AtomicLong();
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(128), runnable -> {
            Thread thread = new Thread(runnable, "realtime-delivery");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());

    public RealtimeDelivery(StringRedisTemplate redis, SimpMessagingTemplate messaging, ObjectMapper mapper,
            @Value("${websocket.redis-channel:cowoker:websocket}") String channel) {
        this.redis = redis; this.messaging = messaging; this.mapper = mapper; this.channel = channel;
    }

    public void enqueue(String destination, JsonNode snapshot) {
        try { workers.execute(() -> publish(destination, snapshot)); }
        catch (RejectedExecutionException ignored) { warn("QUEUE_UNAVAILABLE"); }
    }

    private void publish(String destination, JsonNode snapshot) {
        String degraded = "NO_REDIS_SUBSCRIBERS";
        try {
            Long receivers = redis.convertAndSend(channel, mapper.writeValueAsString(Map.of(
                "destination", destination, "payload", snapshot)));
            if (receivers != null && receivers > 0) return;
        } catch (Exception error) { degraded = error.getClass().getSimpleName(); }
        try {
            messaging.convertAndSend(destination, snapshot);
            warn("LOCAL_FALLBACK:" + degraded);
        } catch (Exception error) {
            // Database commit has already succeeded. Delivery failure must not
            // turn it into an HTTP error that invites the user to resubmit.
            warn("DELIVERY_FAILED:" + degraded + "/" + error.getClass().getSimpleName());
        }
    }

    void warn(String code) {
        degradedEvents.incrementAndGet();
        long now = System.currentTimeMillis(), next = nextWarningAt.get();
        if (now >= next && nextWarningAt.compareAndSet(next, now + 30_000)) {
            // Never include content, credentials, destination IDs or exception messages.
            log.warn("Realtime delivery degraded: code={}, eventsSinceLastWarning={}; clients recover by scoped reads",
                code, degradedEvents.getAndSet(0));
        }
    }

    @PreDestroy
    public void stop() { workers.shutdownNow(); }
}
