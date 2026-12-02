package com.ainodes.modules.humaninteraction.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.LocalDateTime;

@Entity
@Table(name = "human_requests")
public class HumanRequest extends com.ainodes.platform.tenancy.WorkspaceOwned {
    @Id
    private String id;

    @Column(nullable = false)
    private String taskId;
    private String assignmentId;

    @Column(nullable = false)
    private String requesterNodeId;
    private String targetHumanNodeId;

    @Column(nullable = false)
    private String assigneeAccountId;

    @Column(nullable = false)
    private String requestMessageId;
    private String responseMessageId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 50)
    private HumanRequestType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private HumanRequestStatus status = HumanRequestStatus.OPEN;

    @Column(nullable = false, length = 300)
    private String title;

    @Column(nullable = false, length = 4000)
    private String description;

    @Column(columnDefinition = "text")
    private String responseSchemaJson;

    @Column(length = 4000)
    private String responseContent;

    @Column(length = 500)
    private String credentialRef;

    @Column(columnDefinition = "text")
    private String attachmentsJson;

    @Column(length = 1000)
    private String resumeInstruction;

    private LocalDateTime deadlineAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime respondedAt;

    @Version
    private long version;

    @PrePersist
    public void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (status == null) status = HumanRequestStatus.OPEN;
    }

    @PreUpdate
    public void preUpdate() { updatedAt = LocalDateTime.now(); }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
    public String getAssignmentId() { return assignmentId; }
    public void setAssignmentId(String assignmentId) { this.assignmentId = assignmentId; }
    public String getRequesterNodeId() { return requesterNodeId; }
    public void setRequesterNodeId(String requesterNodeId) { this.requesterNodeId = requesterNodeId; }
    public String getTargetHumanNodeId() { return targetHumanNodeId; }
    public void setTargetHumanNodeId(String targetHumanNodeId) { this.targetHumanNodeId = targetHumanNodeId; }
    public String getAssigneeAccountId() { return assigneeAccountId; }
    public void setAssigneeAccountId(String assigneeAccountId) { this.assigneeAccountId = assigneeAccountId; }
    public String getRequestMessageId() { return requestMessageId; }
    public void setRequestMessageId(String requestMessageId) { this.requestMessageId = requestMessageId; }
    public String getResponseMessageId() { return responseMessageId; }
    public void setResponseMessageId(String responseMessageId) { this.responseMessageId = responseMessageId; }
    public HumanRequestType getType() { return type; }
    public void setType(HumanRequestType type) { this.type = type; }
    public HumanRequestStatus getStatus() { return status; }
    public void setStatus(HumanRequestStatus status) { this.status = status; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getResponseSchemaJson() { return responseSchemaJson; }
    public void setResponseSchemaJson(String responseSchemaJson) { this.responseSchemaJson = responseSchemaJson; }
    public String getResponseContent() { return responseContent; }
    public void setResponseContent(String responseContent) { this.responseContent = responseContent; }
    public String getCredentialRef() { return credentialRef; }
    public void setCredentialRef(String credentialRef) { this.credentialRef = credentialRef; }
    public String getAttachmentsJson() { return attachmentsJson; }
    public void setAttachmentsJson(String attachmentsJson) { this.attachmentsJson = attachmentsJson; }
    public String getResumeInstruction() { return resumeInstruction; }
    public void setResumeInstruction(String resumeInstruction) { this.resumeInstruction = resumeInstruction; }
    public LocalDateTime getDeadlineAt() { return deadlineAt; }
    public void setDeadlineAt(LocalDateTime deadlineAt) { this.deadlineAt = deadlineAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public LocalDateTime getRespondedAt() { return respondedAt; }
    public void setRespondedAt(LocalDateTime respondedAt) { this.respondedAt = respondedAt; }
    public long getVersion() { return version; }
}
