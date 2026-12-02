package com.ainodes.platform.migration;

import com.ainodes.modules.collaboration.application.MessageService;
import com.ainodes.modules.collaboration.domain.Message;
import com.ainodes.modules.collaboration.domain.MessageIntent;
import com.ainodes.modules.collaboration.infrastructure.persistence.MessageRepository;
import com.ainodes.modules.scheduling.domain.TaskStatus;
import com.ainodes.modules.scheduling.domain.WorkTask;
import com.ainodes.modules.scheduling.infrastructure.persistence.WorkTaskRepository;
import com.ainodes.modules.topology.domain.Node;
import com.ainodes.modules.topology.domain.NodeType;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.ainodes.modules.workspace.infrastructure.persistence.ArtifactRepository;
import com.ainodes.modules.workspace.application.WorkspaceService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/** One-time, conservative metadata backfill after the V8 storage migration. */
@Service
@Order(Ordered.HIGHEST_PRECEDENCE + 100)
public class StorageMetadataReconciliationService implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(StorageMetadataReconciliationService.class);
    private static final String MARKER = "storage-metadata-v8";

    private final JdbcTemplate jdbcTemplate;
    private final NodeRepository nodeRepository;
    private final ArtifactRepository artifactRepository;
    private final WorkTaskRepository taskRepository;
    private final MessageRepository messageRepository;
    private final MessageService messageService;
    private final WorkspaceService workspaceService;
    private final ObjectMapper objectMapper;

    public StorageMetadataReconciliationService(JdbcTemplate jdbcTemplate,
                                                NodeRepository nodeRepository,
                                                ArtifactRepository artifactRepository,
                                                WorkTaskRepository taskRepository,
                                                MessageRepository messageRepository,
                                                MessageService messageService,
                                                WorkspaceService workspaceService,
                                                ObjectMapper objectMapper) {
        this.jdbcTemplate = jdbcTemplate;
        this.nodeRepository = nodeRepository;
        this.artifactRepository = artifactRepository;
        this.taskRepository = taskRepository;
        this.messageRepository = messageRepository;
        this.messageService = messageService;
        this.workspaceService = workspaceService;
        this.objectMapper = objectMapper;
    }

    @Override
    public void run(ApplicationArguments args) {
        // Historical reconciliation is explicit; unscoped startup must not touch quarantined records.
        if (com.ainodes.platform.tenancy.WorkspaceContext.workspaceId() == null || markerExists()) return;
        try {
            int workspaceFailures = reconcileArtifactHashes();
            int deliveryReceipts = reconcileCompletionDeliveries();
            long unresolvedArtifacts = artifactRepository.findAll().stream()
                .filter(artifact -> artifact.getContentHash() == null || artifact.getContentHash().isBlank())
                .count();
            String details = "deliveryReceipts=" + deliveryReceipts
                + ", unresolvedArtifactHashes=" + unresolvedArtifacts
                + ", workspaceFailures=" + workspaceFailures;
            jdbcTemplate.update("""
                INSERT INTO data_migration_markers (migration_key, completed_at, details)
                VALUES (?, ?, ?)
                """, MARKER, LocalDateTime.now(), details);
            log.info("V8 历史存储元数据整理完成: {}", details);
        } catch (Exception e) {
            // Metadata backfill must not make otherwise valid historical data prevent startup.
            log.error("V8 历史存储元数据整理失败，本次启动继续；下次启动会重试: {}", e.getMessage(), e);
        }
    }

    private int reconcileArtifactHashes() {
        int failures = 0;
        for (Node node : nodeRepository.findAll()) {
            try {
                workspaceService.syncArtifactsFromFilesystem(node.getId());
            } catch (Exception e) {
                failures++;
                log.warn("旧工作区哈希回填失败: nodeId={}, error={}", node.getId(), e.getMessage());
            }
        }
        return failures;
    }

    private int reconcileCompletionDeliveries() {
        int updated = 0;
        for (WorkTask task : taskRepository.findAll()) {
            if (task.getStatus() != TaskStatus.DONE
                    || hasText(task.getCompletionDeliveryMessageId())
                    || !hasText(task.getOriginNodeId())) {
                continue;
            }
            Node origin = nodeRepository.findById(task.getOriginNodeId()).orElse(null);
            if (origin == null || origin.getType() != NodeType.HUMAN) continue;

            Message delivery = latestProvableFinalDelivery(task, origin.getId());
            if (delivery == null) continue;
            List<String> attachments = messageService.parseAttachments(delivery.getAttachments());
            task.setCompletionDeliveryMessageId(delivery.getId());
            if (!hasText(task.getCompletionArtifacts())) {
                task.setCompletionArtifacts(String.join(",", attachments));
            }
            taskRepository.save(task);
            updated++;
        }
        return updated;
    }

    private Message latestProvableFinalDelivery(WorkTask task, String originNodeId) {
        String coordinatorId = hasText(task.getCoordinatorNodeId())
            ? task.getCoordinatorNodeId() : task.getCurrentNodeId();
        List<Message> messages = messageRepository.findByTaskIdOrderByCreatedAtAsc(task.getId());
        for (int index = messages.size() - 1; index >= 0; index--) {
            Message message = messages.get(index);
            if (message.getIntent() != MessageIntent.HUMAN_REPORT
                    || !originNodeId.equals(message.getToNodeId())
                    || coordinatorId == null || !coordinatorId.equals(message.getFromNodeId())
                    || messageService.parseAttachments(message.getAttachments()).isEmpty()) {
                continue;
            }
            try {
                var payload = objectMapper.readTree(message.getStructuredPayload());
                if (payload != null && "FINAL".equals(payload.path("report_type").asText())) {
                    return message;
                }
            } catch (Exception ignored) {
                // Old unstructured reports are intentionally not guessed to be final deliveries.
            }
        }
        return null;
    }

    private boolean markerExists() {
        Integer count = jdbcTemplate.queryForObject(
            "SELECT count(*) FROM data_migration_markers WHERE migration_key=?",
            Integer.class, MARKER);
        return count != null && count > 0;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
