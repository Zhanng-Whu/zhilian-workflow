package com.ainodes.modules.identity.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "workspace_members", uniqueConstraints = @UniqueConstraint(columnNames = {"workspace_id", "account_id"}))
public class WorkspaceMember {
    @Id private String id;
    @Column(nullable = false) private String workspaceId;
    @Column(nullable = false) private String accountId;
    @Column(nullable = false) private String role = "MEMBER";
    private LocalDateTime createdAt;
    @com.fasterxml.jackson.annotation.JsonIgnore
    @Column(columnDefinition = "text") private String capabilitiesJson;
    @Column(nullable = false) private LocalDateTime updatedAt;
    @PrePersist public void initialize() { if (createdAt == null) createdAt = LocalDateTime.now(); if (updatedAt == null) updatedAt = createdAt; }
    @PreUpdate public void touch() { updatedAt = LocalDateTime.now(); }
    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getWorkspaceId() { return workspaceId; }
    public void setWorkspaceId(String workspaceId) { this.workspaceId = workspaceId; }
    public String getAccountId() { return accountId; }
    public void setAccountId(String accountId) { this.accountId = accountId; }
    public String getRole() { return role; }
    public void setRole(String role) { this.role = role; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public String getCapabilitiesJson() { return capabilitiesJson; }
    public void setCapabilitiesJson(String value) { capabilitiesJson = value; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
}
