package com.ainodes.modules.publication.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "publication_drafts")
public class PublicationDraft extends com.ainodes.platform.tenancy.WorkspaceOwned {
    @Id private String id;
    @Column(nullable = false) private String integrationNodeId;
    @Column(nullable = false) private String requesterNodeId;
    private String taskId;
    private String targetConnectionId;
    private String targetAccountId;
    @Column(nullable = false) private long targetAccountGeneration;
    @Column(nullable = false) private int revision = 1;
    @Column(columnDefinition = "text") private String historyJson = "[]";
    @Column(nullable = false, length = 200) private String title;
    @Column(nullable = false, columnDefinition = "text") private String content;
    @Column(columnDefinition = "text") private String tagsJson;
    @Column(nullable = false, length = 40) private String visibility = "PUBLIC";
    @Column(nullable = false) private boolean originalContent;
    private LocalDateTime scheduleAt;
    @Column(nullable = false) private String scheduleTimezone = "Asia/Shanghai";
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 50) private PublicationStatus status;
    @Column(length = 2000) private String rejectionReason;
    private String reviewerAccountId;
    private LocalDateTime reviewedAt;
    private String externalNoteId;
    @Column(length = 2000) private String externalNoteUrl;
    @Column(length = 4000) private String lastError;
    @Column(nullable = false, length = 64) private String snapshotHash;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private LocalDateTime publishedAt;
    @Version private long version;

    @PrePersist void prePersist() { LocalDateTime now = LocalDateTime.now(); if (createdAt == null) createdAt = now; updatedAt = now; }
    @PreUpdate void preUpdate() { updatedAt = LocalDateTime.now(); }

    public String getId() { return id; } public void setId(String v) { id = v; }
    public String getIntegrationNodeId() { return integrationNodeId; } public void setIntegrationNodeId(String v) { integrationNodeId = v; }
    public String getRequesterNodeId() { return requesterNodeId; } public void setRequesterNodeId(String v) { requesterNodeId = v; }
    public String getTaskId() { return taskId; } public void setTaskId(String v) { taskId = v; }
    public String getTitle() { return title; } public void setTitle(String v) { title = v; }
    public String getContent() { return content; } public void setContent(String v) { content = v; }
    public String getTagsJson() { return tagsJson; } public void setTagsJson(String v) { tagsJson = v; }
    public String getVisibility() { return visibility; } public void setVisibility(String v) { visibility = v; }
    public boolean isOriginalContent() { return originalContent; } public void setOriginalContent(boolean v) { originalContent = v; }
    public LocalDateTime getScheduleAt() { return scheduleAt; } public void setScheduleAt(LocalDateTime v) { scheduleAt = v; }
    public String getScheduleTimezone() { return scheduleTimezone; } public void setScheduleTimezone(String value) { scheduleTimezone = value; }
    public PublicationStatus getStatus() { return status; } public void setStatus(PublicationStatus v) { status = v; }
    public String getRejectionReason() { return rejectionReason; } public void setRejectionReason(String v) { rejectionReason = v; }
    public String getReviewerAccountId() { return reviewerAccountId; } public void setReviewerAccountId(String v) { reviewerAccountId = v; }
    public LocalDateTime getReviewedAt() { return reviewedAt; } public void setReviewedAt(LocalDateTime v) { reviewedAt = v; }
    public String getExternalNoteId() { return externalNoteId; } public void setExternalNoteId(String v) { externalNoteId = v; }
    public String getExternalNoteUrl() { return externalNoteUrl; } public void setExternalNoteUrl(String v) { externalNoteUrl = v; }
    public String getLastError() { return lastError; } public void setLastError(String v) { lastError = v; }
    public String getSnapshotHash() { return snapshotHash; } public void setSnapshotHash(String v) { snapshotHash = v; }
    public LocalDateTime getCreatedAt() { return createdAt; } public LocalDateTime getUpdatedAt() { return updatedAt; }
    public LocalDateTime getPublishedAt() { return publishedAt; } public void setPublishedAt(LocalDateTime v) { publishedAt = v; }
    public String getTargetConnectionId() { return targetConnectionId; } public void setTargetConnectionId(String value) { targetConnectionId = value; }
    public String getTargetAccountId() { return targetAccountId; } public void setTargetAccountId(String value) { targetAccountId = value; }
    public long getTargetAccountGeneration() { return targetAccountGeneration; } public void setTargetAccountGeneration(long value) { targetAccountGeneration = value; }
    public int getRevision() { return revision; } public void setRevision(int value) { revision = value; }
    public String getHistoryJson() { return historyJson; } public void setHistoryJson(String value) { historyJson = value; }
    public long getVersion() { return version; }
}
