package com.ainodes.modules.integration.xiaohongshu.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "xiaohongshu_cache_entries", uniqueConstraints = @UniqueConstraint(
    name = "uk_xhs_cache_node_type_key", columnNames = {"node_id", "cache_type", "cache_key"}))
public class XiaohongshuCacheEntry extends com.ainodes.platform.tenancy.WorkspaceOwned {
    @Id private String id;
    @Column(nullable = false) private String nodeId;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 40) private XiaohongshuCacheType cacheType;
    @Column(nullable = false, length = 500) private String cacheKey;
    @Column(columnDefinition = "text") private String payloadJson;
    @Column(columnDefinition = "text") private String requestJson;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 30) private XiaohongshuSyncStatus status;
    @Column(nullable = false) private int priority;
    private LocalDateTime requestedAt;
    private LocalDateTime startedAt;
    private Long queueMillis;
    private Long remoteMillis;
    private String connectionId;
    @Column(nullable = false) private long accountGeneration;
    @Column(nullable = false) private int consecutiveFailures;
    @Column(nullable = false) private boolean retryPending;
    public int getConsecutiveFailures() { return consecutiveFailures; }
    public void setConsecutiveFailures(int value) { consecutiveFailures=value; }
    public boolean isRetryPending() { return retryPending; }
    public void setRetryPending(boolean value) { retryPending=value; }
    private LocalDateTime syncedAt;
    private LocalDateTime nextRefreshAt;
    @Column(length = 4000) private String lastError;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    @Version private long version;

    @PrePersist void prePersist() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) createdAt = now;
        updatedAt = now;
        if (status == null) status = XiaohongshuSyncStatus.PENDING;
    }
    @PreUpdate void preUpdate() { updatedAt = LocalDateTime.now(); }

    public String getId() { return id; } public void setId(String value) { id = value; }
    public String getNodeId() { return nodeId; } public void setNodeId(String value) { nodeId = value; }
    public XiaohongshuCacheType getCacheType() { return cacheType; } public void setCacheType(XiaohongshuCacheType value) { cacheType = value; }
    public String getCacheKey() { return cacheKey; } public void setCacheKey(String value) { cacheKey = value; }
    public String getRequestJson() { return requestJson; } public void setRequestJson(String value) { requestJson = value; }
    public String getPayloadJson() { return payloadJson; } public void setPayloadJson(String value) { payloadJson = value; }
    public XiaohongshuSyncStatus getStatus() { return status; } public void setStatus(XiaohongshuSyncStatus value) { status = value; }
    public int getPriority() { return priority; } public void setPriority(int value) { priority = value; }
    public LocalDateTime getRequestedAt() { return requestedAt; } public void setRequestedAt(LocalDateTime value) { requestedAt = value; }
    public LocalDateTime getSyncedAt() { return syncedAt; } public void setSyncedAt(LocalDateTime value) { syncedAt = value; }
    public LocalDateTime getNextRefreshAt() { return nextRefreshAt; } public void setNextRefreshAt(LocalDateTime value) { nextRefreshAt = value; }
    public String getLastError() { return lastError; } public void setLastError(String value) { lastError = value; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public LocalDateTime getStartedAt() { return startedAt; } public void setStartedAt(LocalDateTime value) { startedAt = value; }
    public Long getQueueMillis() { return queueMillis; } public void setQueueMillis(Long value) { queueMillis = value; }
    public Long getRemoteMillis() { return remoteMillis; } public void setRemoteMillis(Long value) { remoteMillis = value; }
    public String getConnectionId() { return connectionId; } public void setConnectionId(String value) { connectionId = value; }
    public long getAccountGeneration() { return accountGeneration; } public void setAccountGeneration(long value) { accountGeneration = value; }
    public long getVersion() { return version; }
}
