package com.ainodes.modules.scheduling.engine;

import com.ainodes.modules.scheduling.domain.OutboxEvent;
import com.ainodes.modules.scheduling.infrastructure.persistence.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

@Service
public class OutboxPublisherService {
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisherService.class);

    private final OutboxEventRepository repository;
    private final StringRedisTemplate redis;

    @Value("${execution.stream-key:cowoker:execution}") private String streamKey;

    public OutboxPublisherService(OutboxEventRepository repository, StringRedisTemplate redis) {
        this.repository = repository;
        this.redis = redis;
    }

    @Scheduled(fixedDelayString = "${execution.outbox-publish-delay-ms:500}")
    @Transactional
    @com.ainodes.platform.tenancy.WorkspaceScheduled
    public void publishPending() {
        for (OutboxEvent event : repository.findPendingForPublish(PageRequest.of(0, 100))) {
            try {
                RecordId recordId = redis.opsForStream().add(StreamRecords.mapBacked(Map.of(
                    "workspaceId", event.getWorkspaceId(),
                    "eventId", event.getId(),
                    "eventType", event.getEventType(),
                    "payload", event.getPayload()
                )).withStreamKey(streamKey));
                if (recordId == null) throw new IllegalStateException("Redis 未返回 Stream record id");
                event.setStatus("PUBLISHED");
                event.setPublishedAt(LocalDateTime.now());
                event.setAttempts(event.getAttempts() + 1);
                event.setLastError(null);
                repository.save(event);
            } catch (Exception e) {
                event.setAttempts(event.getAttempts() + 1);
                event.setLastError(shortText(e.getMessage()));
                repository.save(event);
                log.warn("Outbox 发布失败: eventId={}, error={}", event.getId(), e.getMessage());
                break;
            }
        }
    }

    private String shortText(String value) {
        if (value == null) return "unknown";
        return value.length() <= 2000 ? value : value.substring(0, 2000);
    }
}
