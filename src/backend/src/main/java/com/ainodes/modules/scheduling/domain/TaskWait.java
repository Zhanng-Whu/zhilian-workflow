package com.ainodes.modules.scheduling.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.time.LocalDateTime;

/** Durable wait registration for a node that ended a run intentionally. */
@Entity
@Table(name = "task_waits")
public class TaskWait extends com.ainodes.platform.tenancy.WorkspaceOwned {
    @Id
    private String id;

    @Column(nullable = false)
    private String taskId;
    private int instructionRevision;
    public int getInstructionRevision(){return instructionRevision;}
    public void setInstructionRevision(int value){instructionRevision=value;}

    @Column(nullable = false)
    private String nodeId;

    private String assignmentId;

    @Column(length = 12000)
    private String waitForJson;

    @Column(length = 2000)
    private String wakeOnJson;

    @Column(length = 500, nullable = false)
    private String reason;

    private LocalDateTime deadlineAt;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TaskWaitStatus status = TaskWaitStatus.ACTIVE;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime wokenAt;

    @PrePersist
    public void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (status == null) status = TaskWaitStatus.ACTIVE;
    }

    @PreUpdate
    public void preUpdate() { updatedAt = LocalDateTime.now(); }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
    public String getNodeId() { return nodeId; }
    public void setNodeId(String nodeId) { this.nodeId = nodeId; }
    public String getAssignmentId() { return assignmentId; }
    public void setAssignmentId(String assignmentId) { this.assignmentId = assignmentId; }
    public String getWaitForJson() { return waitForJson; }
    public void setWaitForJson(String waitForJson) { this.waitForJson = waitForJson; }
    public String getWakeOnJson() { return wakeOnJson; }
    public void setWakeOnJson(String wakeOnJson) { this.wakeOnJson = wakeOnJson; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public LocalDateTime getDeadlineAt() { return deadlineAt; }
    public void setDeadlineAt(LocalDateTime deadlineAt) { this.deadlineAt = deadlineAt; }
    public TaskWaitStatus getStatus() { return status; }
    public void setStatus(TaskWaitStatus status) { this.status = status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public LocalDateTime getWokenAt() { return wokenAt; }
    public void setWokenAt(LocalDateTime wokenAt) { this.wokenAt = wokenAt; }
}
