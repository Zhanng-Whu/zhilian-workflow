package com.ainodes.modules.workspace.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "artifacts")
public class Artifact extends com.ainodes.platform.tenancy.WorkspaceOwned {

    @Id
    private String id;

    @Column(nullable = false)
    private String nodeId;

    @Column(nullable = false)
    private String fileName;

    private String fileType;
    private String taskId;
    private int instructionRevision;
    public String getTaskId(){return taskId;}
    public void setTaskId(String value){taskId=value;}
    public int getInstructionRevision(){return instructionRevision;}
    public void setInstructionRevision(int value){instructionRevision=value;}

    private String sourceNodeId;

    @Column(length = 64)
    private String contentHash;

    @Column(length = 64)
    private String sourceContentHash;

    @Column(length = 120)
    private String transformSignature;

    private long fileSize;

    private int version = 1;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
        if (updatedAt == null) updatedAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getNodeId() { return nodeId; }
    public void setNodeId(String nodeId) { this.nodeId = nodeId; }
    public String getFileName() { return fileName; }
    public void setFileName(String fileName) { this.fileName = fileName; }
    public String getFileType() { return fileType; }
    public void setFileType(String fileType) { this.fileType = fileType; }
    public String getSourceNodeId() { return sourceNodeId; }
    public void setSourceNodeId(String sourceNodeId) { this.sourceNodeId = sourceNodeId; }
    public String getContentHash() { return contentHash; }
    public void setContentHash(String contentHash) { this.contentHash = contentHash; }
    public String getSourceContentHash() { return sourceContentHash; }
    public void setSourceContentHash(String sourceContentHash) { this.sourceContentHash = sourceContentHash; }
    public String getTransformSignature() { return transformSignature; }
    public void setTransformSignature(String transformSignature) { this.transformSignature = transformSignature; }
    public long getFileSize() { return fileSize; }
    public void setFileSize(long fileSize) { this.fileSize = fileSize; }
    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
