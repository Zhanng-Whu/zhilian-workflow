package com.ainodes.platform.tenancy;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;

@MappedSuperclass
public abstract class WorkspaceOwned {
    @Column(name = "workspace_id", nullable = false, updatable = false)
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    private String workspaceId = WorkspaceContext.workspaceId();
    public String getWorkspaceId() { return workspaceId; }
    public void setWorkspaceId(String workspaceId) { this.workspaceId = workspaceId; }
    @PrePersist
    protected void assignWorkspace() {
        if (workspaceId == null) workspaceId = WorkspaceContext.requireWorkspaceId();
        WorkspaceContext.requireSame(workspaceId);
    }
    @PreUpdate @PreRemove
    protected void checkWorkspace() { WorkspaceContext.requireSame(workspaceId); }
}
