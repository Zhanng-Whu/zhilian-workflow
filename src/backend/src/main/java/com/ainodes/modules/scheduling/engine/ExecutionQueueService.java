package com.ainodes.modules.scheduling.engine;

import com.ainodes.platform.configuration.DynamicRuntimeConfigService;
import com.ainodes.modules.humaninteraction.application.HumanRequestService;
import com.ainodes.modules.collaboration.domain.*;
import com.ainodes.modules.scheduling.domain.TaskStatus;
import com.ainodes.modules.topology.domain.*;
import com.ainodes.modules.identity.infrastructure.persistence.AccountRepository;
import com.ainodes.modules.collaboration.infrastructure.persistence.MessageRepository;
import com.ainodes.modules.scheduling.infrastructure.persistence.WorkTaskRepository;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.modules.collaboration.application.MessageService;
import com.ainodes.modules.topology.application.NodeService;
import com.ainodes.platform.failure.FailureAnalyzer;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class ExecutionQueueService {
    private static final Logger log = LoggerFactory.getLogger(ExecutionQueueService.class);

    private final NodeService nodeService;
    private final NodeRepository nodeRepo;
    private final MessageService messageService;
    private final MessageRepository messageRepo;
    private final WorkTaskRepository taskRepo;
    private final AccountRepository accountRepo;
    private final NodeExecutionHandler nodeExecutionHandler;
    private final ExecutionOutboxService outboxService;
    private final TaskWaitService taskWaitService;
    private final HumanRequestService humanRequestService;
    private final ExecutionIdempotencyService idempotencyService;
    private final RedisNodeLockService lockService;
    private final DynamicRuntimeConfigService dynamicConfig;
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final ExecutorService workers;
    private final ExecutorService nodeExecutions;
    @org.springframework.beans.factory.annotation.Autowired
    private com.ainodes.modules.identity.application.WorkspaceAccessService workspaceAccess;
    @org.springframework.beans.factory.annotation.Autowired
    private com.ainodes.modules.scheduling.infrastructure.persistence.OutboxEventRepository outboxRepository;
    @org.springframework.beans.factory.annotation.Autowired
    private com.ainodes.platform.tenancy.WorkspaceQuotaService workspaceQuota;
    @org.springframework.beans.factory.annotation.Autowired
    private com.ainodes.modules.workspace.application.ContainerService containers;
    @org.springframework.beans.factory.annotation.Autowired private NodeExecutionGeneration generations;
    @org.springframework.beans.factory.annotation.Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
    @org.springframework.beans.factory.annotation.Autowired private ExecutionAttemptService executionAttempts;
    @org.springframework.beans.factory.annotation.Autowired private com.ainodes.modules.scheduling.application.TaskInstructionService taskInstructions;
    private final AtomicInteger activeWorkers = new AtomicInteger();
    private final String consumerId = UUID.randomUUID().toString();
    private final AtomicBoolean groupReady = new AtomicBoolean(false);

    @Value("${execution.stream-key:cowoker:execution}") private String streamKey;
    @Value("${execution.dead-letter-stream-key:cowoker:execution:dlq}") private String deadLetterStreamKey;
    @Value("${execution.consumer-group:cowoker-backend}") private String consumerGroup;
    @Value("${execution.pending-idle-seconds:120}") private int pendingIdleSeconds;
    @Value("${execution.max-deliveries:5}") private int maxDeliveries;

    public ExecutionQueueService(NodeService nodeService, NodeRepository nodeRepo,
                                 MessageService messageService, MessageRepository messageRepo,
                                 WorkTaskRepository taskRepo,
                                 AccountRepository accountRepo, NodeExecutionHandler nodeExecutionHandler,
                                 ExecutionOutboxService outboxService,
                                 TaskWaitService taskWaitService,
                                 HumanRequestService humanRequestService,
                                 ExecutionIdempotencyService idempotencyService,
                                 RedisNodeLockService lockService,
                                 DynamicRuntimeConfigService dynamicConfig,
                                 StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.nodeService = nodeService;
        this.nodeRepo = nodeRepo;
        this.messageService = messageService;
        this.messageRepo = messageRepo;
        this.taskRepo = taskRepo;
        this.accountRepo = accountRepo;
        this.nodeExecutionHandler = nodeExecutionHandler;
        this.outboxService = outboxService;
        this.taskWaitService = taskWaitService;
        this.humanRequestService = humanRequestService;
        this.idempotencyService = idempotencyService;
        this.lockService = lockService;
        this.dynamicConfig = dynamicConfig;
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.workers = Executors.newCachedThreadPool();
        this.nodeExecutions = Executors.newCachedThreadPool();
    }

    public void enqueue(String nodeId) { outboxService.enqueue(nodeId, null, false); }
    public void enqueueForced(String nodeId) { outboxService.enqueue(nodeId, null, true); }
    public void enqueueTrigger(String nodeId,String triggerId) { outboxService.enqueue(nodeId,triggerId,false); }

    /** Compatibility method: rounds are now isolated per task chain in Redis. */
    public void resetRoundCount() { }

    @Scheduled(fixedDelayString = "${execution.consume-delay-ms:250}")
    public void consume() {
        int available = availableWorkerSlots();
        if (!ensureConsumerGroup() || available == 0) return;
        try {
            readAndDispatch(ReadOffset.from("0-0"), available);
            available = availableWorkerSlots();
            if (available > 0) readAndDispatch(ReadOffset.lastConsumed(), available);
        } catch (Exception e) {
            log.warn("读取 Redis 执行流失败: {}", e.getMessage());
        }
    }

    private void readAndDispatch(ReadOffset offset, int count) {
        List<MapRecord<String, Object, Object>> records = redis.opsForStream().read(
            Consumer.from(consumerGroup, consumerId), StreamReadOptions.empty().count(count),
            StreamOffset.create(streamKey, offset));
        if (records == null) return;
        for (MapRecord<String, Object, Object> record : records) {
            if (activeWorkers.incrementAndGet() > Math.max(1, dynamicConfig.current().executionConcurrency())) {
                activeWorkers.decrementAndGet();
                break;
            }
            workers.submit(() -> {
                try { process(record); }
                finally { activeWorkers.decrementAndGet(); }
            });
        }
    }

    private int availableWorkerSlots() {
        return Math.max(0, Math.max(1, dynamicConfig.current().executionConcurrency()) - activeWorkers.get());
    }

    private void process(MapRecord<String, Object, Object> record) {
        String workspace = value(record, "workspaceId");
        if (workspace == null || !workspaceAccess.listActiveWorkspaceIds().contains(workspace)) {
            // Old unscoped queue entries cannot execute. Their durable outbox remains quarantined.
            acknowledge(record); return;
        }
        try (var ignored = com.ainodes.platform.tenancy.WorkspaceContext.open(workspace, null)) {
            var event = outboxRepository.findById(value(record, "eventId")).orElse(null);
            if (event == null || !java.util.Objects.equals(event.getPayload(), value(record, "payload"))) {
                acknowledge(record); return;
            }
            processInWorkspace(record);
        }
    }

    private void processInWorkspace(MapRecord<String, Object, Object> record) {
        String eventId = value(record, "eventId");
        String payloadJson = value(record, "payload");
        String failedNodeId = null;
        String failedTriggerMessageId = null;
        String attemptId = null;
        String retryKey = eventId;
        if (eventId == null || payloadJson == null) {
            acknowledge(record);
            return;
        }
        try {
            if (Boolean.TRUE.equals(redis.hasKey(retryDelayKey(eventId)))) return;
            if (idempotencyService.isCompleted(eventId)) {
                acknowledge(record);
                return;
            }
            Map<String, Object> payload = objectMapper.readValue(payloadJson, new TypeReference<>() {});
            String nodeId = String.valueOf(payload.get("nodeId"));
            if (!java.util.Objects.equals(payload.get("workspaceId"), com.ainodes.platform.tenancy.WorkspaceContext.workspaceId())
                    || nodeRepo.findById(nodeId).isEmpty()) { acknowledge(record); return; }
            String triggerMessageId = nullableText(payload.get("triggerMessageId"));
            String requestedBy = nullableText(payload.get("requestedByAccountId"));
            // Background jobs inherit the node's responsible member; durable user jobs retain their actor.
            if (requestedBy == null) requestedBy = nodeRepo.findById(nodeId).map(Node::getOwnerAccountId).orElse(null);
            if (requestedBy == null || !workspaceAccess.hasCapability(com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(), requestedBy, "task.run")) {
                rejectUnauthorizedExecution(eventId,nodeId,triggerMessageId);
                acknowledge(record); return;
            }
            if (!String.valueOf(payload.getOrDefault("executionGeneration", "0")).equals(stopGeneration(nodeId))) {
                acknowledge(record); return;
            }
            failedNodeId = nodeId;
            boolean force = Boolean.parseBoolean(String.valueOf(payload.getOrDefault("force", false)));
            failedTriggerMessageId = triggerMessageId;
            retryKey = triggerMessageId == null ? eventId : nodeId + ":" + triggerMessageId;
            if(Boolean.TRUE.equals(redis.hasKey(retryDelayKey(retryKey))))return;
            Message triggerMessage = triggerMessageId == null ? null
                : messageRepo.findById(triggerMessageId).orElse(null);
            if (triggerMessage != null
                    && nodeId.equals(triggerMessage.getToNodeId())
                    && hasTerminalTask(triggerMessage)) {
                retireTriggerMessage(triggerMessage);
                idempotencyService.claim(eventId, nodeId, consumerId);
                idempotencyService.complete(eventId);
                acknowledge(record);
                return;
            }
            if (!force && triggerMessageId != null && messageRepo.findById(triggerMessageId)
                    .filter(message -> nodeId.equals(message.getToNodeId()))
                    .filter(message -> !message.isProcessed())
                    .filter(Message::isExecutionRequired)
                    .isEmpty()) {
                idempotencyService.claim(eventId, nodeId, consumerId);
                idempotencyService.complete(eventId);
                acknowledge(record);
                return;
            }
            if (!force && triggerMessageId == null) {
                List<Message> pending = messageRepo
                    .findByToNodeIdAndProcessedFalseAndExecutionRequiredTrueOrderByCreatedAtAsc(nodeId);
                pending.stream().filter(this::hasTerminalTask).forEach(this::retireTriggerMessage);
                if (pending.stream().noneMatch(message -> !hasTerminalTask(message))) {
                    idempotencyService.claim(eventId, nodeId, consumerId);
                    idempotencyService.complete(eventId);
                    acknowledge(record);
                    return;
                }
            }

            try (var actorScope = com.ainodes.platform.tenancy.WorkspaceContext.open(com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(), requestedBy);
                 AutoCloseable spaceSlot = workspaceQuota.tryExecutionSlot(dynamicConfig.current().nodeTimeoutSeconds());
                 RedisNodeLockService.Lease lease = spaceSlot == null ? null : lockService.tryAcquire(nodeId)) {
                if (lease == null) return;
                if (!idempotencyService.claim(eventId, nodeId, consumerId)) {
                    if (idempotencyService.isCompleted(eventId)) acknowledge(record);
                    return;
                }
                if(executionAttempts!=null && triggerMessage!=null)attemptId=executionAttempts.begin(triggerMessage.getTaskId(),triggerMessage.getInstructionRevision(),nodeId,triggerMessageId,null,"RUN",0);
                if(executionAttempts!=null)executionAttempts.linkEvent(attemptId,eventId);
                enforceRoundLimit(eventId, triggerMessageId);
                executeNodeWithTimeout(nodeId, triggerMessageId, lease, String.valueOf(payload.getOrDefault("executionGeneration", "0")));
                if(executionAttempts!=null)executionAttempts.finish(attemptId,"SUCCEEDED",0,null,null);
                if (!lease.isValid() && !workspaceAccess.hasCapability(com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(), requestedBy, "task.run")) {
                    rejectUnauthorizedExecution(eventId,nodeId,triggerMessageId);
                    acknowledge(record); return;
                }
                if (!lease.isValid() && triggerMessage != null && triggerMessage.getTaskId() != null && taskRepo.findById(triggerMessage.getTaskId())
                        .map(task -> task.getStatus() == TaskStatus.CANCELLED).orElse(false)) {
                    idempotencyService.complete(eventId); acknowledge(record); return;
                }
                if (!lease.isValid() && !String.valueOf(payload.getOrDefault("executionGeneration", "0")).equals(stopGeneration(nodeId))) {
                    idempotencyService.complete(eventId); acknowledge(record); return;
                }

                if (!lease.isValid()) throw new IllegalStateException("节点锁续租失败，事件保留待恢复");
                idempotencyService.complete(eventId);
                acknowledge(record);
            }
        } catch (Exception e) {
            if(executionAttempts!=null)executionAttempts.finish(attemptId,"FAILED",0,null,ProviderRetryPolicy.code(e));
            if(failedTriggerMessageId!=null && messageRepo.findById(failedTriggerMessageId).map(this::hasTerminalTask).orElse(false)) {
                idempotencyService.complete(eventId);acknowledge(record);return;
            }
            String reason = FailureAnalyzer.describe(e);
            idempotencyService.fail(eventId, reason);
            int deliveries = idempotencyService.attempts(eventId);
            if (deliveries == 0) deliveries = Math.max(1, maxDeliveries);
            redis.opsForValue().set(retryDelayKey(retryKey), "1", Duration.ofSeconds(30));
            if (deliveries >= Math.max(1, maxDeliveries) || ProviderRetryPolicy.finalFailure(e)) {
                redis.opsForStream().add(StreamRecords.mapBacked(Map.of(
                    "eventId", eventId, "payload", payloadJson, "error", reason
                )).withStreamKey(deadLetterStreamKey));
                finalizeFailedTask(failedNodeId, failedTriggerMessageId);
                acknowledge(record);
                if (failedNodeId != null && !failedNodeId.isBlank()) notifyHumanOfError(failedNodeId, reason);
                log.error("执行事件进入死信流: eventId={}, reason={}", eventId, reason);
            } else {
                log.warn("执行事件失败，等待重试: eventId={}, delivery={}, reason={}", eventId, deliveries, reason);
            }
        }
    }

    private void executeNodeWithTimeout(String nodeId, String triggerMessageId,
                                        RedisNodeLockService.Lease lease, String generation) {
        DynamicRuntimeConfigService.Snapshot snapshot = dynamicConfig.current();
        if (!generation.equals(stopGeneration(nodeId))) { lease.invalidate(); return; }
        Future<?> execution = nodeExecutions.submit(com.ainodes.platform.tenancy.WorkspaceContext.capture(
            () -> executeNode(nodeId, triggerMessageId, lease, snapshot, generation)));
        int timeout = Math.max(30, snapshot.nodeTimeoutSeconds());
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeout);
            while (true) {
                try { execution.get(1, TimeUnit.SECONDS); break; }
                catch (TimeoutException pending) {
                    boolean stopped = !lease.isValid() || !workspaceAccess.hasCapability(com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(), com.ainodes.platform.tenancy.WorkspaceContext.accountId(), "task.run") || !generation.equals(stopGeneration(nodeId)) || !workspaceAccess.listActiveWorkspaceIds()
                        .contains(com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId());
                    if (triggerMessageId != null) stopped |= messageRepo.findById(triggerMessageId)
                        .map(Message::getTaskId).flatMap(taskRepo::findById)
                        .map(task -> task.getStatus() == TaskStatus.CANCELLED).orElse(false);
                    if (stopped) {
                        lease.invalidate(); execution.cancel(true); containers.destroyContainer(nodeId);
                        nodeService.updateStatus(nodeId, NodeStatus.IDLE);
                        return;
                    }
                    if (System.nanoTime() >= deadline) throw pending;
                }
            }
        } catch (TimeoutException e) {
            lease.invalidate();
            execution.cancel(true);
            String reason = "执行超时：超过 " + timeout + " 秒未完成，已释放分布式节点锁";
            nodeService.markError(nodeId, reason);
            throw new IllegalStateException(reason, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            lease.invalidate();
            execution.cancel(true);
            throw new IllegalStateException("执行线程已中断", e);
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtime) throw runtime;
            throw new IllegalStateException(cause == null ? e.getMessage() : cause.getMessage(), cause);
        }
    }

    private void executeNode(String nodeId, String triggerMessageId, RedisNodeLockService.Lease lease,
                             DynamicRuntimeConfigService.Snapshot snapshot, String generation) {
        if (!generation.equals(stopGeneration(nodeId))) { lease.invalidate(); return; }
        Node node = nodeRepo.findById(nodeId).orElseThrow(() -> new IllegalArgumentException("节点不存在: " + nodeId));
        nodeService.assertAiOwnerReady(node);
        // A durable event can wait for a lease and a worker after its first check.
        // Re-read the captured actor's current grants at the actual execution boundary.
        if (!workspaceAccess.hasCapability(com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(),
                com.ainodes.platform.tenancy.WorkspaceContext.accountId(), "task.run")) {
            lease.invalidate(); return;
        }
        dynamicConfig.pin(snapshot);
        com.ainodes.platform.tenancy.ExecutionFence.install(() -> lease.isValid()
            && generations.cachedMatches(nodeId, generation));
        try {
            nodeService.updateStatus(nodeId, NodeStatus.PROCESSING);
            nodeExecutionHandler.execute(nodeId, triggerMessageId);
            if (lease.isValid()) {
                boolean waitingForHuman = triggerMessageId != null
                    && messageRepo.findById(triggerMessageId)
                        .map(Message::getTaskId)
                        .filter(taskId -> !taskId.isBlank())
                        .map(taskId -> humanRequestService.hasOpenRequest(taskId, nodeId))
                        .orElse(false);
                nodeService.updateStatus(nodeId,
                    waitingForHuman ? NodeStatus.WAITING_INPUT : NodeStatus.IDLE);
            }
        } catch (Exception e) {
            if(triggerMessageId!=null && messageRepo.findById(triggerMessageId).map(this::hasTerminalTask).orElse(false)) {
                nodeService.updateStatus(nodeId,NodeStatus.IDLE);return;
            }
            String reason = FailureAnalyzer.describe(e);
            if (lease.isValid()) {
                nodeService.markError(nodeId, reason);
            }
            throw e;
        } finally {
            com.ainodes.platform.tenancy.ExecutionFence.clear();
            dynamicConfig.clearPinned();
            log.debug("节点执行结束: nodeId={}, configVersion={}", nodeId, snapshot.version());
        }
    }

    private void enforceRoundLimit(String eventId, String triggerMessageId) {
        String chainId = triggerMessageId == null ? eventId : messageRepo.findById(triggerMessageId)
            .map(Message::getTaskId).filter(id -> !id.isBlank()).orElse(triggerMessageId);
        String key = "cowoker:workspace:" + com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId() + ":execution:rounds:" + chainId;
        Long round = redis.opsForValue().increment(key);
        if (Long.valueOf(1).equals(round)) redis.expire(key, Duration.ofHours(24));
        int maxRounds = Math.max(1, dynamicConfig.current().maxRounds());
        if (round != null && round > maxRounds) throw new IllegalStateException("任务链执行轮次已达上限 " + maxRounds);
    }

    @Scheduled(fixedDelayString = "${execution.pending-recovery-delay-ms:30000}", initialDelayString = "${execution.pending-recovery-delay-ms:30000}")
    public void recoverPending() {
        if (!ensureConsumerGroup()) return;
        try {
            redis.execute((RedisCallback<Object>) connection -> connection.execute("XAUTOCLAIM",
                bytes(streamKey), bytes(consumerGroup), bytes(consumerId),
                bytes(String.valueOf(Math.max(30, pendingIdleSeconds) * 1000L)), bytes("0-0"),
                bytes("COUNT"), bytes("100")));
        } catch (Exception e) {
            log.warn("恢复 Redis Pending 事件失败: {}", e.getMessage());
        }
    }

    @Scheduled(fixedDelayString = "${execution.stall-sweep-ms:45000}", initialDelayString = "${execution.stall-sweep-ms:45000}")
    @com.ainodes.platform.tenancy.WorkspaceScheduled
    public void resumeStalledNodes() {
        for (Node node : nodeRepo.findAll()) {
            if (node.getType() != NodeType.AI || node.getStatus() == NodeStatus.ERROR) continue;
            List<Message> pending = messageRepo
                .findByToNodeIdAndProcessedFalseAndExecutionRequiredTrueOrderByCreatedAtAsc(node.getId());
            pending.stream().filter(this::hasTerminalTask).forEach(this::retireTriggerMessage);
            List<Message> runnable = pending.stream().filter(message -> !hasTerminalTask(message)).toList();
            if (runnable.isEmpty()) continue;
            // Preserve the durable actor even if this sweep runs before the original
            // event is consumed; otherwise a null-actor retry could borrow the node owner.
            for (Message trigger : runnable) {
                if (!taskWaitService.shouldEnqueue(trigger)) continue;
                RecoveryIdentity identity = recoveryIdentity(node,trigger);
                if (identity.actorId() == null || !workspaceAccess.hasCapability(
                        com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(),identity.actorId(),"task.run")) {
                    rejectUnauthorizedExecution(identity.eventId(),node.getId(),trigger.getId());
                    continue;
                }
                String cooldown = "cowoker:workspace:" + com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId() + ":execution:resume:" + node.getId();
                if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(cooldown,"1",Duration.ofMinutes(1)))) {
                    try (var actor = com.ainodes.platform.tenancy.WorkspaceContext.open(
                            com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(),identity.actorId())) {
                        outboxService.enqueue(node.getId(),trigger.getId(),false);
                    }
                }
                break;
            }
        }
    }

    private record RecoveryIdentity(String eventId,String actorId) {}
    private RecoveryIdentity recoveryIdentity(Node node,Message message) {
        // Existing workspace index limits the lookup to this tenant. Query only the
        // matching node/trigger, never load all historical events into application memory.
        var rows=jdbc.queryForList("SELECT id,payload FROM outbox_events WHERE workspace_id=? AND aggregate_id=? AND payload::jsonb->>'triggerMessageId'=? ORDER BY created_at,id LIMIT 1",
            com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId(),node.getId(),message.getId());
        if (rows.isEmpty()) return new RecoveryIdentity(null,node.getOwnerAccountId());
        try {
            var payload=objectMapper.readValue(String.valueOf(rows.get(0).get("payload")),new TypeReference<Map<String,Object>>() {});
            if (!java.util.Objects.equals(payload.get("workspaceId"),com.ainodes.platform.tenancy.WorkspaceContext.workspaceId())
                    || !java.util.Objects.equals(payload.get("nodeId"),node.getId())
                    || !java.util.Objects.equals(payload.get("triggerMessageId"),message.getId()))
                throw new IllegalStateException("恢复事件的归属与触发消息不一致");
            String actor=nullableText(payload.get("requestedByAccountId"));
            return new RecoveryIdentity(String.valueOf(rows.get(0).get("id")),actor==null?node.getOwnerAccountId():actor);
        } catch (Exception error) { throw new IllegalStateException("无法核验恢复事件的原始发起者",error); }
    }

    private void rejectUnauthorizedExecution(String eventId,String nodeId,String triggerMessageId) {
        String reason="发起者已失去组织任务执行权限，该次执行已停止";
        if (triggerMessageId != null) messageRepo.findById(triggerMessageId)
            .filter(message -> nodeId.equals(message.getToNodeId())).ifPresent(message -> {
                retireTriggerMessage(message); // Retain history, exclude it from the stalled-message sweeper.
                if (message.getTaskId()==null || message.getTaskId().isBlank()) return;
                taskRepo.findById(message.getTaskId()).filter(task -> !task.getStatus().isTerminal()).ifPresent(task -> {
                    String note=reason+"（触发消息 "+message.getId()+"）";
                    String summary=task.getSummary()==null?"":task.getSummary();
                    if (!summary.contains(note)) task.setSummary(summary.substring(0,Math.min(summary.length(),Math.max(0,3998-note.length())))+"\n"+note);
                    boolean otherPending=messageRepo.findByTaskIdOrderByCreatedAtAsc(task.getId()).stream()
                        .anyMatch(other -> !message.getId().equals(other.getId()) && !other.isProcessed() && other.isExecutionRequired());
                    if (!otherPending && (task.getCurrentNodeId()==null || nodeId.equals(task.getCurrentNodeId()))) {
                        task.setStatus(TaskStatus.CANCELLED); task.setCompletedAt(java.time.LocalDateTime.now());
                        taskWaitService.cancelActiveForTask(task.getId()); humanRequestService.cancelOpenForTask(task.getId());
                    }
                    taskRepo.save(task);
                });
            });
        if (eventId != null) {
            idempotencyService.claim(eventId,nodeId,consumerId);
            idempotencyService.fail(eventId,reason);
            idempotencyService.complete(eventId); // Delivery handled; last_error retains the authorization reason.
        }
        log.warn("执行因授权失效终止: eventId={}, nodeId={}",eventId,nodeId);
    }

    @org.springframework.transaction.annotation.Transactional
    public void stopNode(String nodeId) {
        nodeRepo.findById(nodeId).orElseThrow(() -> new IllegalArgumentException("节点不存在"));
        generations.advance(nodeId);
        messageRepo.findByToNodeIdAndProcessedFalseAndExecutionRequiredTrueOrderByCreatedAtAsc(nodeId)
            .forEach(this::retireTriggerMessage);
        nodeService.updateStatus(nodeId, NodeStatus.IDLE);
    }
    private String stopGeneration(String nodeId) {
        return generations.current(nodeId);
    }

    private boolean hasTerminalTask(Message message) {
        if (message == null || message.getTaskId() == null || message.getTaskId().isBlank()) return false;
        return taskRepo.findById(message.getTaskId())
            .map(task -> task.getStatus().isTerminal() || task.getInstructionRevision()!=message.getInstructionRevision())
            .orElse(false);
    }

    private void retireTriggerMessage(Message message) {
        if (message == null || (message.isProcessed() && !message.isExecutionRequired())) return;
        message.setProcessed(true);
        message.setExecutionRequired(false);
        messageRepo.save(message);
    }

    private void finalizeFailedTask(String nodeId, String triggerMessageId) {
        if(triggerMessageId==null)return;
        messageRepo.findById(triggerMessageId).ifPresent(message->{
            if(message.getTaskId()==null)return;
            taskRepo.findById(message.getTaskId()).ifPresent(task->{
                java.util.function.Function<com.ainodes.modules.scheduling.domain.WorkTask,Void> finish=current->{
                    if(current.getStatus().isTerminal() || current.getInstructionRevision()!=message.getInstructionRevision())return null;
                    retireTriggerMessage(message);
                    current.setStatus(TaskStatus.FAILED);current.setCompletedAt(java.time.LocalDateTime.now());
                    current.setCurrentNodeId(nodeId);taskRepo.save(current);
                    taskWaitService.cancelActiveForTask(current.getId());humanRequestService.cancelOpenForTask(current.getId());return null;
                };
                try { if(taskInstructions!=null)taskInstructions.action(task,message.getInstructionRevision(),finish);else finish.apply(task); }
                catch(com.ainodes.modules.scheduling.application.TaskInstructionService.StaleRevision ignored) { }
            });
        });
    }

    private boolean ensureConsumerGroup() {
        if (groupReady.get()) return true;
        try {
            if (!Boolean.TRUE.equals(redis.hasKey(streamKey))) {
                redis.opsForStream().add(StreamRecords.mapBacked(Map.of("bootstrap", "true")).withStreamKey(streamKey));
            }
            try { redis.opsForStream().createGroup(streamKey, ReadOffset.from("0-0"), consumerGroup); }
            catch (Exception e) {
                if (!hasCauseMessage(e, "BUSYGROUP")) throw e;
            }
            groupReady.set(true);
            return true;
        } catch (Exception e) {
            log.warn("Redis Stream 消费组暂不可用: {}", e.getMessage());
            return false;
        }
    }

    private void acknowledge(MapRecord<String, Object, Object> record) {
        redis.opsForStream().acknowledge(streamKey, consumerGroup, record.getId());
        redis.opsForStream().delete(streamKey, record.getId());
    }

    private String value(MapRecord<String, Object, Object> record, String key) {
        Object value = record.getValue().get(key);
        return value == null ? null : String.valueOf(value);
    }
    private String nullableText(Object value) {
        return value == null || "null".equals(String.valueOf(value)) ? null : String.valueOf(value);
    }
    private boolean hasCauseMessage(Throwable error, String expected) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth++ < 20) {
            if (current.getMessage() != null && current.getMessage().contains(expected)) return true;
            if (current.getCause() == current) break;
            current = current.getCause();
        }
        return false;
    }
    private byte[] bytes(String value) { return value.getBytes(StandardCharsets.UTF_8); }
    private String retryDelayKey(String eventId) { return "cowoker:workspace:" + com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId() + ":execution:retry-delay:" + eventId; }

    private void notifyHumanOfError(String failedNodeId, String errorMsg) {
        try {
            Node failed = nodeRepo.findById(failedNodeId).orElse(null);
            String failedName = failed != null ? failed.getName() : failedNodeId;
            String ownerLine = "";
            if (failed != null && failed.getOwnerAccountId() != null) {
                String ownerName = accountRepo.findById(failed.getOwnerAccountId()).map(a -> a.getName()).orElse(null);
                if (ownerName != null) ownerLine = "\n责任人：" + ownerName + "（请优先联系该负责人处理）";
            } else if (failed != null) ownerLine = "\n该节点未设置责任人，建议尽快指定。";
            for (Node human : nodeRepo.findAll().stream().filter(n -> n.getType() == NodeType.HUMAN).toList()) {
                messageService.createMessage(failedNodeId, human.getId(),
                    "节点「" + failedName + "」执行失败：" + errorMsg + ownerLine,
                    MessageType.SYSTEM_ERROR, List.of(), null, null,
                    "节点执行失败：" + failedName, false);
            }
        } catch (Exception ex) {
            log.warn("推送错误通知失败: {}", ex.getMessage());
        }
    }

    @PreDestroy public void shutdown() {
        workers.shutdownNow();
        nodeExecutions.shutdownNow();
    }
}
