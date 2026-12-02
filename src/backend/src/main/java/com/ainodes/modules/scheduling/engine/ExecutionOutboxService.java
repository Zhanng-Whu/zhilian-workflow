package com.ainodes.modules.scheduling.engine;

import com.ainodes.modules.scheduling.domain.OutboxEvent;
import com.ainodes.modules.scheduling.infrastructure.persistence.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class ExecutionOutboxService {

    @org.springframework.beans.factory.annotation.Autowired private NodeExecutionGeneration generations;
    private final OutboxEventRepository repository;
    private final ObjectMapper objectMapper;

    public ExecutionOutboxService(OutboxEventRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    public OutboxEvent enqueue(String nodeId, String triggerMessageId, boolean force) {
        try {
            OutboxEvent event = new OutboxEvent();
            event.setId(UUID.randomUUID().toString());
            event.setAggregateType("NODE");
            event.setAggregateId(nodeId);
            event.setEventType("NODE_EXECUTION_REQUESTED");
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("executionGeneration", generations.current(nodeId));
            payload.put("workspaceId", com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId());
            payload.put("requestedByAccountId", com.ainodes.platform.tenancy.WorkspaceContext.accountId());
            payload.put("eventId", event.getId());
            payload.put("nodeId", nodeId);
            payload.put("triggerMessageId", triggerMessageId);
            payload.put("force", force);
            event.setPayload(objectMapper.writeValueAsString(payload));
            return repository.save(event);
        } catch (Exception e) {
            throw new IllegalStateException("创建执行 Outbox 事件失败", e);
        }
    }
}
