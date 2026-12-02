package com.ainodes.modules.integration.domain;

import com.ainodes.modules.topology.domain.IntegrationProvider;
import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "integration_connections")
public class IntegrationConnection extends com.ainodes.platform.tenancy.WorkspaceOwned {
    @Id private String id;
    @Column(nullable = false, unique = true) private String nodeId;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 50) private IntegrationProvider provider;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 40) private IntegrationAuthStatus authStatus = IntegrationAuthStatus.UNKNOWN;
    @Column(nullable = false) private long accountGeneration = 1;
    private String externalAccountId;
    private String externalAccountName;
    private LocalDateTime lastCheckedAt;
    private LocalDateTime lastAuthenticatedAt;
    @Column(length = 2000) private String lastError;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    @Column(nullable = false) private boolean legacyWorkspaceEndpoint;
    @Version private long version;

    @PrePersist void prePersist() { LocalDateTime now = LocalDateTime.now(); if (createdAt == null) createdAt = now; updatedAt = now; }
    @PreUpdate void preUpdate() { updatedAt = LocalDateTime.now(); }

    public String getId() { return id; } public void setId(String id) { this.id = id; }
    public String getNodeId() { return nodeId; } public void setNodeId(String nodeId) { this.nodeId = nodeId; }
    public IntegrationProvider getProvider() { return provider; } public void setProvider(IntegrationProvider provider) { this.provider = provider; }
    public IntegrationAuthStatus getAuthStatus() { return authStatus; } public void setAuthStatus(IntegrationAuthStatus authStatus) { this.authStatus = authStatus; }
    public String getExternalAccountId() { return externalAccountId; } public void setExternalAccountId(String value) { this.externalAccountId = value; }
    public String getExternalAccountName() { return externalAccountName; } public void setExternalAccountName(String value) { this.externalAccountName = value; }
    public LocalDateTime getLastCheckedAt() { return lastCheckedAt; } public void setLastCheckedAt(LocalDateTime value) { this.lastCheckedAt = value; }
    public LocalDateTime getLastAuthenticatedAt() { return lastAuthenticatedAt; } public void setLastAuthenticatedAt(LocalDateTime value) { this.lastAuthenticatedAt = value; }
    public String getLastError() { return lastError; } public void setLastError(String value) { this.lastError = value; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public long getAccountGeneration() { return accountGeneration; }
    public void setAccountGeneration(long value) { accountGeneration = value; }
    public boolean isLegacyWorkspaceEndpoint() { return legacyWorkspaceEndpoint; }
    public void setLegacyWorkspaceEndpoint(boolean value) { legacyWorkspaceEndpoint = value; }
    public long getVersion() { return version; }
}
