package com.ainodes.modules.collaboration.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "messages")
public class Message extends com.ainodes.platform.tenancy.WorkspaceOwned {

    @Id
    private String id;

    @Column(nullable = false)
    private String fromNodeId;

    @Column(nullable = false)
    private String toNodeId;

    @Column(length = 100000)
    private String content;

    private String taskId;

   private String parentMessageId;

    private int instructionRevision = 0;
    public int getInstructionRevision() { return instructionRevision; }
    public void setInstructionRevision(int value) { instructionRevision = value; }

    @Column(length = 2000)
    private String summary;

    @Column(name = "message_round")
    private int round = 0;

    @Enumerated(EnumType.STRING)
    private MessageType type;

    @Enumerated(EnumType.STRING)
    @Column(length = 80)
    private MessageIntent intent = MessageIntent.LEGACY_CHAT;

    private String assignmentId;

    private boolean requiresResponse = false;

    private boolean executionRequired = false;

    @Column(columnDefinition = "text")
    private String structuredPayload;

    @Column(length = 4000)
    private String attachments;

    @Column(columnDefinition = "text")
    private String artifactManifestJson;
    public String getArtifactManifestJson() { return artifactManifestJson; }
    public void setArtifactManifestJson(String value) { artifactManifestJson = value; }

    @Column(length = 50000)
    private String thinkingContent;

    private boolean processed = false;

    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getFromNodeId() { return fromNodeId; }
    public void setFromNodeId(String fromNodeId) { this.fromNodeId = fromNodeId; }
    public String getToNodeId() { return toNodeId; }
    public void setToNodeId(String toNodeId) { this.toNodeId = toNodeId; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
    public String getParentMessageId() { return parentMessageId; }
    public void setParentMessageId(String parentMessageId) { this.parentMessageId = parentMessageId; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public int getRound() { return round; }
    public void setRound(int round) { this.round = round; }
    public MessageType getType() { return type; }
    public void setType(MessageType type) { this.type = type; }
    public MessageIntent getIntent() { return intent; }
    public void setIntent(MessageIntent intent) { this.intent = intent; }
    public String getAssignmentId() { return assignmentId; }
    public void setAssignmentId(String assignmentId) { this.assignmentId = assignmentId; }
    public boolean isRequiresResponse() { return requiresResponse; }
    public void setRequiresResponse(boolean requiresResponse) { this.requiresResponse = requiresResponse; }
    public boolean isExecutionRequired() { return executionRequired; }
    public void setExecutionRequired(boolean executionRequired) { this.executionRequired = executionRequired; }
    public String getStructuredPayload() { return structuredPayload; }
    public void setStructuredPayload(String structuredPayload) { this.structuredPayload = structuredPayload; }
    public String getAttachments() { return attachments; }
    public void setAttachments(String attachments) { this.attachments = attachments; }
    public String getThinkingContent() { return thinkingContent; }
    public void setThinkingContent(String thinkingContent) { this.thinkingContent = thinkingContent; }
    public boolean isProcessed() { return processed; }
    public void setProcessed(boolean processed) { this.processed = processed; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
