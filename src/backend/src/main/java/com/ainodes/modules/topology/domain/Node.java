package com.ainodes.modules.topology.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "nodes")
public class Node extends com.ainodes.platform.tenancy.WorkspaceOwned {

    @Id
    private String id;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private NodeType type;

    @Enumerated(EnumType.STRING)
    @Column(length = 50)
    private IntegrationProvider integrationProvider;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private NodeStatus status = NodeStatus.IDLE;

    @Column(columnDefinition = "text")
    private String prompt;

    // 责任人账号 ID（AI 节点出问题时优先归属的负责人）
    private String ownerAccountId;

    // 部门归属：同部门节点默认可通信，但通信本身不会创建拓扑边
    private String departmentId;
    private String departmentName;

    // 最近一次故障的详细原因（状态为 ERROR 时有效）
    @Column(length = 2000)
    private String lastError;
    private LocalDateTime lastErrorAt;

    @Column(name = "position_x")
    private double positionX = 100;

    @Column(name = "position_y")
    private double positionY = 100;

    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
        if (status == null) status = NodeStatus.IDLE;
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public NodeType getType() { return type; }
    public void setType(NodeType type) { this.type = type; }
    public IntegrationProvider getIntegrationProvider() { return integrationProvider; }
    public void setIntegrationProvider(IntegrationProvider integrationProvider) { this.integrationProvider = integrationProvider; }
    public NodeStatus getStatus() { return status; }
    public void setStatus(NodeStatus status) { this.status = status; }
    public String getPrompt() { return prompt; }
    public void setPrompt(String prompt) { this.prompt = prompt; }
    public String getOwnerAccountId() { return ownerAccountId; }
    public void setOwnerAccountId(String ownerAccountId) { this.ownerAccountId = ownerAccountId; }
    public String getDepartmentId() { return departmentId; }
    public void setDepartmentId(String departmentId) { this.departmentId = departmentId; }
    public String getDepartmentName() { return departmentName; }
    public void setDepartmentName(String departmentName) { this.departmentName = departmentName; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public LocalDateTime getLastErrorAt() { return lastErrorAt; }
    public void setLastErrorAt(LocalDateTime lastErrorAt) { this.lastErrorAt = lastErrorAt; }
    public double getPositionX() { return positionX; }
    public void setPositionX(double positionX) { this.positionX = positionX; }
    public double getPositionY() { return positionY; }
    public void setPositionY(double positionY) { this.positionY = positionY; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
