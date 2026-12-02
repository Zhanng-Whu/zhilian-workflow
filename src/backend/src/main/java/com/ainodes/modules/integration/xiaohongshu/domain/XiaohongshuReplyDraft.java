package com.ainodes.modules.integration.xiaohongshu.domain;

import com.ainodes.modules.publication.domain.PublicationStatus;
import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "xiaohongshu_reply_drafts")
public class XiaohongshuReplyDraft extends com.ainodes.platform.tenancy.WorkspaceOwned {
    @Id private String id;
    @Column(nullable = false) private String integrationNodeId;
    @Column(nullable = false) private String requesterNodeId;
    private String taskId;
    private String targetConnectionId;
    private String targetAccountId;
    @Column(nullable = false) private long targetAccountGeneration;
    @Column(nullable = false) private int revision = 1;
    @Column(columnDefinition = "text") private String historyJson = "[]";
    @Column(nullable = false) private String commentId;
    @Column(length = 1000) private String commentPreview;
    @Column(nullable = false, length = 2000) private String content;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 50) private PublicationStatus status;
    @Column(length = 2000) private String rejectionReason;
    private String reviewerAccountId;
    private LocalDateTime reviewedAt;
    @Column(length = 4000) private String lastError;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    @Version private long version;
    @PrePersist void prePersist() { LocalDateTime now = LocalDateTime.now(); if (createdAt == null) createdAt = now; updatedAt = now; }
    @PreUpdate void preUpdate() { updatedAt = LocalDateTime.now(); }
    public String getId() { return id; } public void setId(String v) { id = v; }
    public String getIntegrationNodeId() { return integrationNodeId; } public void setIntegrationNodeId(String v) { integrationNodeId = v; }
    public String getRequesterNodeId() { return requesterNodeId; } public void setRequesterNodeId(String v) { requesterNodeId = v; }
    public String getTaskId() { return taskId; } public void setTaskId(String v) { taskId = v; }
    public String getCommentId() { return commentId; } public void setCommentId(String v) { commentId = v; }
    public String getCommentPreview() { return commentPreview; } public void setCommentPreview(String v) { commentPreview = v; }
    public String getContent() { return content; } public void setContent(String v) { content = v; }
    public PublicationStatus getStatus() { return status; } public void setStatus(PublicationStatus v) { status = v; }
    public String getRejectionReason() { return rejectionReason; } public void setRejectionReason(String v) { rejectionReason = v; }
    public String getReviewerAccountId() { return reviewerAccountId; } public void setReviewerAccountId(String v) { reviewerAccountId = v; }
    public LocalDateTime getReviewedAt() { return reviewedAt; } public void setReviewedAt(LocalDateTime v) { reviewedAt = v; }
    public String getLastError() { return lastError; } public void setLastError(String v) { lastError = v; }
    public LocalDateTime getCreatedAt() { return createdAt; } public LocalDateTime getUpdatedAt() { return updatedAt; }
    public String getTargetConnectionId() { return targetConnectionId; } public void setTargetConnectionId(String value) { targetConnectionId = value; }
    public String getTargetAccountId() { return targetAccountId; } public void setTargetAccountId(String value) { targetAccountId = value; }
    public long getTargetAccountGeneration() { return targetAccountGeneration; } public void setTargetAccountGeneration(long value) { targetAccountGeneration = value; }
    public int getRevision() { return revision; } public void setRevision(int value) { revision = value; }
    public String getHistoryJson() { return historyJson; } public void setHistoryJson(String value) { historyJson = value; }
    public long getVersion() { return version; }
}
