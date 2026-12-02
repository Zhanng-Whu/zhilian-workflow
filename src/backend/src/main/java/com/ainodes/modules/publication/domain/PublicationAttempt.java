package com.ainodes.modules.publication.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "publication_attempts")
public class PublicationAttempt extends com.ainodes.platform.tenancy.WorkspaceOwned {
    @Id private String id;
    @Column(nullable = false) private String draftId;
    @Column(nullable = false, unique = true) private String idempotencyKey;
    @Column(nullable = false, length = 40) private String status;
    @Column(length = 4000) private String responseSummary;
    @Column(nullable = false) private LocalDateTime createdAt;
    private LocalDateTime finishedAt;
    @PrePersist void prePersist() { if (createdAt == null) createdAt = LocalDateTime.now(); }
    public String getId() { return id; } public void setId(String v) { id = v; }
    public String getDraftId() { return draftId; } public void setDraftId(String v) { draftId = v; }
    public String getIdempotencyKey() { return idempotencyKey; } public void setIdempotencyKey(String v) { idempotencyKey = v; }
    public String getStatus() { return status; } public void setStatus(String v) { status = v; }
    public String getResponseSummary() { return responseSummary; } public void setResponseSummary(String v) { responseSummary = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; } public void setFinishedAt(LocalDateTime v) { finishedAt = v; }
}
