package com.ainodes.modules.scheduling.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "execution_runs")
public class ExecutionRun extends com.ainodes.platform.tenancy.WorkspaceOwned {

    @Id
    private String id;

    @Column(nullable = false)
    private String nodeId;

    private String taskId;
   private String triggerMessageId;

    private int instructionRevision = 0;
    public int getInstructionRevision() { return instructionRevision; }
    public void setInstructionRevision(int value) { instructionRevision = value; }
    private String contextSnapshotId;
    @Column(length = 64)
    private String configVersion;

    private int roundNumber = 0;

    @Column(length = 50)
    private String status;

    @Column(length = 4000)
    private String errorMessage;

    @Column(columnDefinition = "text")
    private String thinkingContent;

    private LocalDateTime thinkingUpdatedAt;

    private LocalDateTime startedAt;
    private LocalDateTime finishedAt;

    @PrePersist
    public void prePersist() {
        if (startedAt == null) startedAt = LocalDateTime.now();
        if (status == null) status = "RUNNING";
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getNodeId() { return nodeId; }
    public void setNodeId(String nodeId) { this.nodeId = nodeId; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
    public String getTriggerMessageId() { return triggerMessageId; }
    public void setTriggerMessageId(String triggerMessageId) { this.triggerMessageId = triggerMessageId; }
    public String getContextSnapshotId() { return contextSnapshotId; }
    public void setContextSnapshotId(String contextSnapshotId) { this.contextSnapshotId = contextSnapshotId; }
    public String getConfigVersion() { return configVersion; }
    public void setConfigVersion(String configVersion) { this.configVersion = configVersion; }
    public int getRoundNumber() { return roundNumber; }
    public void setRoundNumber(int roundNumber) { this.roundNumber = roundNumber; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public String getThinkingContent() { return thinkingContent; }
    public void setThinkingContent(String thinkingContent) { this.thinkingContent = thinkingContent; }
    public LocalDateTime getThinkingUpdatedAt() { return thinkingUpdatedAt; }
    public void setThinkingUpdatedAt(LocalDateTime thinkingUpdatedAt) { this.thinkingUpdatedAt = thinkingUpdatedAt; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public void setFinishedAt(LocalDateTime finishedAt) { this.finishedAt = finishedAt; }
}
