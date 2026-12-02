package com.ainodes.modules.scheduling.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "task_assignments")
public class TaskAssignment extends com.ainodes.platform.tenancy.WorkspaceOwned {
    @Id
    private String id;

    @Column(nullable = false)
    private String taskId;

   private String parentAssignmentId;

    private int instructionRevision = 0;
    public int getInstructionRevision() { return instructionRevision; }
    public void setInstructionRevision(int value) { instructionRevision = value; }

    @Column(nullable = false)
    private String assignerNodeId;

    @Column(nullable = false)
    private String assigneeNodeId;

    @Column(nullable = false, length = 2000)
    private String objective;

    @Column(columnDefinition = "text")
    private String contractJson;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 80)
    private AssignmentStatus status = AssignmentStatus.PENDING;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime completedAt;

    @PrePersist
    public void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (status == null) status = AssignmentStatus.PENDING;
    }

    @PreUpdate
    public void preUpdate() { updatedAt = LocalDateTime.now(); }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getTaskId() { return taskId; }
    public void setTaskId(String taskId) { this.taskId = taskId; }
    public String getParentAssignmentId() { return parentAssignmentId; }
    public void setParentAssignmentId(String parentAssignmentId) { this.parentAssignmentId = parentAssignmentId; }
    public String getAssignerNodeId() { return assignerNodeId; }
    public void setAssignerNodeId(String assignerNodeId) { this.assignerNodeId = assignerNodeId; }
    public String getAssigneeNodeId() { return assigneeNodeId; }
    public void setAssigneeNodeId(String assigneeNodeId) { this.assigneeNodeId = assigneeNodeId; }
    public String getObjective() { return objective; }
    public void setObjective(String objective) { this.objective = objective; }
    public String getContractJson() { return contractJson; }
    public void setContractJson(String contractJson) { this.contractJson = contractJson; }
    public AssignmentStatus getStatus() { return status; }
    public void setStatus(AssignmentStatus status) { this.status = status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
    public LocalDateTime getCompletedAt() { return completedAt; }
    public void setCompletedAt(LocalDateTime completedAt) { this.completedAt = completedAt; }
}
