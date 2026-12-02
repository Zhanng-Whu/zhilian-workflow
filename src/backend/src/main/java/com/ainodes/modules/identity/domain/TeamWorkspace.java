package com.ainodes.modules.identity.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

/** Product workspace: data/runtime isolation boundary, distinct from a node's file workspace. */
@Entity
@Table(name = "team_workspaces")
public class TeamWorkspace {
    @Id private String id;
    @Column(nullable = false) private String name;
    @Column(nullable = false) private String status = "ACTIVE";
    private LocalDateTime createdAt;
    @Column(updatable = false) private String createdByAccountId;
    @Column(nullable = false, updatable = false) private String creationSource = "LEGACY_UNKNOWN";
    @Column(length = 100, updatable = false) private String createRequestId;
    @Column(length = 64, updatable = false) private String creationRequestHash;
    @Column(length = 2000) private String description;
    @Column(length = 1000) private String iconUrl;
    @Column(nullable = false) private LocalDateTime updatedAt;
    private LocalDateTime archivedAt;
    private String archivedBy;
    @Column(nullable = false) private int maxConcurrentTasks = 3;
    @Column(nullable = false) private long storageLimitBytes = 1_073_741_824L;
    @Column(nullable = false) private long modelTokenLimit = 1_000_000L;
    @PrePersist public void initialize() { if (createdAt == null) createdAt = LocalDateTime.now(); if (updatedAt == null) updatedAt = createdAt; }
    @PreUpdate public void touch() { updatedAt = LocalDateTime.now(); }
    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public String getCreatedByAccountId() { return createdByAccountId; }
    public void setCreatedByAccountId(String value) { createdByAccountId = value; }
    public String getCreationSource() { return creationSource; }
    public void setCreationSource(String value) { creationSource = value; }
    public String getCreateRequestId() { return createRequestId; }
    public void setCreateRequestId(String value) { createRequestId = value; }
    public String getCreationRequestHash() { return creationRequestHash; }
    public void setCreationRequestHash(String value) { creationRequestHash = value; }
    public String getDescription() { return description; }
    public void setDescription(String value) { description = value; }
    public String getIconUrl() { return iconUrl; }
    public void setIconUrl(String value) { iconUrl = value; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public LocalDateTime getArchivedAt() { return archivedAt; }
    public void setArchivedAt(LocalDateTime value) { archivedAt = value; }
    public String getArchivedBy() { return archivedBy; }
    public void setArchivedBy(String value) { archivedBy = value; }
    public int getMaxConcurrentTasks() { return maxConcurrentTasks; }
    public void setMaxConcurrentTasks(int value) { maxConcurrentTasks = value; }
    public long getStorageLimitBytes() { return storageLimitBytes; }
    public void setStorageLimitBytes(long value) { storageLimitBytes = value; }
    public long getModelTokenLimit() { return modelTokenLimit; }
    public void setModelTokenLimit(long value) { modelTokenLimit = value; }
}
