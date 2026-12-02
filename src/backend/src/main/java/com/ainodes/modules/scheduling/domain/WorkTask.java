package com.ainodes.modules.scheduling.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "work_tasks")
public class WorkTask extends com.ainodes.platform.tenancy.WorkspaceOwned {

    @Id
    private String id;

    @Column(nullable = false, length = 500)
    private String title;

    @Column(length = 4000)
    private String summary;

    /** Root task objective, inputs, constraints, deliverables and acceptance criteria. */
    @Column(columnDefinition = "text")
    private String contractJson;

    @Column(columnDefinition = "text")
    private String completionEvidenceJson;

    @Column(length = 4000)
    private String completionArtifacts;

    private String completionDeliveryMessageId;

    @Column(columnDefinition = "text")
    private String remainingRisksJson;

   private String originNodeId;

    private int instructionRevision = 0;
    public int getInstructionRevision() { return instructionRevision; }
    public void setInstructionRevision(int value) { instructionRevision = value; }
    private String coordinatorNodeId;
    private String currentNodeId;

    @Enumerated(EnumType.STRING)
    private TaskStatus status = TaskStatus.CREATED;

    private int roundCount = 0;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime completedAt;

    @PrePersist
    public void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (status == null) status = TaskStatus.CREATED;
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getSummary() { return summary; }
    public void setSummary(String summary) { this.summary = summary; }
    public String getContractJson() { return contractJson; }
    public void setContractJson(String contractJson) { this.contractJson = contractJson; }
    public String getCompletionEvidenceJson() { return completionEvidenceJson; }
    public void setCompletionEvidenceJson(String completionEvidenceJson) { this.completionEvidenceJson = completionEvidenceJson; }
    public String getCompletionArtifacts() { return completionArtifacts; }
    public void setCompletionArtifacts(String completionArtifacts) { this.completionArtifacts = completionArtifacts; }
    public String getCompletionDeliveryMessageId() { return completionDeliveryMessageId; }
    public void setCompletionDeliveryMessageId(String completionDeliveryMessageId) { this.completionDeliveryMessageId = completionDeliveryMessageId; }
    public String getRemainingRisksJson() { return remainingRisksJson; }
    public void setRemainingRisksJson(String remainingRisksJson) { this.remainingRisksJson = remainingRisksJson; }
    public String getOriginNodeId() { return originNodeId; }
    public void setOriginNodeId(String originNodeId) { this.originNodeId = originNodeId; }
    public String getCoordinatorNodeId() { return coordinatorNodeId; }
    public void setCoordinatorNodeId(String coordinatorNodeId) { this.coordinatorNodeId = coordinatorNodeId; }
    public String getCurrentNodeId() { return currentNodeId; }
    public void setCurrentNodeId(String currentNodeId) { this.currentNodeId = currentNodeId; }
    public TaskStatus getStatus() { return status; }
    public void setStatus(TaskStatus status) { this.status = status; }
    public int getRoundCount() { return roundCount; }
    public void setRoundCount(int roundCount) { this.roundCount = roundCount; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }
}
