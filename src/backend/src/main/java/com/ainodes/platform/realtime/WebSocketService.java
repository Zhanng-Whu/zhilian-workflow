package com.ainodes.platform.realtime;

import com.ainodes.modules.workspace.domain.Artifact;
import com.ainodes.modules.collaboration.domain.Message;
import com.ainodes.modules.topology.domain.Node;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.HashMap;
import java.util.Map;

@Service
public class WebSocketService {

    @Autowired
    private RealtimeDelivery delivery;

    @Autowired
    private ObjectMapper objectMapper;

    public void pushNodeStatus(Node node) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("nodeId", node.getId());
        payload.put("status", node.getStatus().name());
        payload.put("name", node.getName());
        payload.put("error", node.getLastError());
        payload.put("errorAt", node.getLastErrorAt() != null ? node.getLastErrorAt().toString() : null);
        broadcast("/topic/nodes/" + node.getId() + "/status", payload);
    }

    public void pushNewMessage(String toNodeId, Message message) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("messageId", message.getId());
        payload.put("fromNodeId", message.getFromNodeId());
        payload.put("toNodeId", message.getToNodeId());
        payload.put("content", message.getContent());
        payload.put("type", message.getType().name());
        payload.put("attachments", message.getAttachments());
        payload.put("taskId", message.getTaskId());
        payload.put("parentMessageId", message.getParentMessageId());
        payload.put("summary", message.getSummary());
        payload.put("round", message.getRound());
        payload.put("createdAt", message.getCreatedAt().toString());
        broadcast("/topic/nodes/" + toNodeId + "/message", payload);
    }

    public void pushArtifactUpdate(String nodeId, Artifact artifact) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("artifactId", artifact.getId());
        payload.put("fileName", artifact.getFileName());
        payload.put("fileType", artifact.getFileType());
        payload.put("fileSize", artifact.getFileSize());
        payload.put("version", artifact.getVersion());
        payload.put("updatedAt", artifact.getUpdatedAt().toString());
        broadcast("/topic/nodes/" + nodeId + "/artifact", payload);
    }

    public void pushEdgeActivity(String sourceNodeId, String targetNodeId) {
        pushEdgeActivity(sourceNodeId, targetNodeId, null, null);
    }

    public void pushEdgeActivity(String sourceNodeId, String targetNodeId,
                                 String messageType, String attachments) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("sourceNodeId", sourceNodeId);
        payload.put("targetNodeId", targetNodeId);
        payload.put("messageType", messageType != null ? messageType : "CHAT");
        payload.put("attachments", attachments);
        payload.put("timestamp", System.currentTimeMillis());
        broadcast("/topic/nodes/" + sourceNodeId + "/edge-activity", payload);
        broadcast("/topic/nodes/" + targetNodeId + "/edge-activity", payload);
    }

    public void pushCanvasGenerationProgress(String requestId, String phase, String detail,
                                             int progress, String status) {
        if (requestId == null || requestId.isBlank()) return;
        Map<String, Object> payload = new HashMap<>();
        payload.put("requestId", requestId);
        payload.put("phase", phase);
        payload.put("detail", detail);
        payload.put("progress", Math.max(0, Math.min(100, progress)));
        payload.put("status", status == null ? "RUNNING" : status);
        payload.put("timestamp", System.currentTimeMillis());
        broadcast("/topic/canvas/generation/" + requestId, payload);
    }

    public void pushWorkspaceEvent(String topicSuffix, Object payload) {
        if (topicSuffix == null || topicSuffix.contains("..") || topicSuffix.contains("*"))
            throw new IllegalArgumentException("Invalid event destination");
        broadcast("/topic/" + topicSuffix, payload);
    }

    private void broadcast(String originalDestination, Object payload) {
        String destination = "/topic/workspaces/"
            + com.ainodes.platform.tenancy.WorkspaceContext.requireWorkspaceId()
            + originalDestination.substring("/topic".length());
        final com.fasterxml.jackson.databind.JsonNode snapshot;
        try {
            // Freeze nested mutable payloads on the originating thread, before
            // leaving its transaction/workspace context or queuing background work.
            snapshot = objectMapper.valueToTree(payload);
        } catch (Exception error) {
            delivery.warn("PAYLOAD_ENCODING_FAILED:" + error.getClass().getSimpleName());
            return;
        }
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { delivery.enqueue(destination, snapshot); }
            });
            return;
        }
        delivery.enqueue(destination, snapshot);
    }
}
