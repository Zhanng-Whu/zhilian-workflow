package com.ainodes.modules.publication.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "publication_assets")
public class PublicationAsset extends com.ainodes.platform.tenancy.WorkspaceOwned {
    @Id private String id;
    @Column(nullable = false) private String draftId;
    @Column(nullable = false) private String artifactId;
    @Column(nullable = false) private String sourceNodeId;
    @Column(columnDefinition = "bytea") private byte[] snapshotBytes;
    @Column(nullable = false, length = 500) private String fileName;
    @Column(nullable = false, length = 64) private String contentHash;
    @Column(nullable = false) private int sortOrder;
    @Column(nullable = false) private int revision = 1;
    @Column(nullable = false, unique = true, length = 128) private String accessToken;
    @Column(nullable = false) private LocalDateTime accessExpiresAt;
    @Column(nullable = false) private LocalDateTime createdAt;
    @PrePersist void prePersist() { if (createdAt == null) createdAt = LocalDateTime.now(); }
    public int getRevision() { return revision; } public void setRevision(int value) { revision = value; }
    public byte[] getSnapshotBytes() { return snapshotBytes; } public void setSnapshotBytes(byte[] value) { snapshotBytes = value; }
    public String getId() { return id; } public void setId(String v) { id = v; }
    public String getDraftId() { return draftId; } public void setDraftId(String v) { draftId = v; }
    public String getArtifactId() { return artifactId; } public void setArtifactId(String v) { artifactId = v; }
    public String getSourceNodeId() { return sourceNodeId; } public void setSourceNodeId(String v) { sourceNodeId = v; }
    public String getFileName() { return fileName; } public void setFileName(String v) { fileName = v; }
    public String getContentHash() { return contentHash; } public void setContentHash(String v) { contentHash = v; }
    public int getSortOrder() { return sortOrder; } public void setSortOrder(int v) { sortOrder = v; }
    public String getAccessToken() { return accessToken; } public void setAccessToken(String v) { accessToken = v; }
    public LocalDateTime getAccessExpiresAt() { return accessExpiresAt; } public void setAccessExpiresAt(LocalDateTime v) { accessExpiresAt = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
