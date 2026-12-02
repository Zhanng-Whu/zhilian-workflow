package com.ainodes.modules.topology.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "edge_blocks", uniqueConstraints = {
    @UniqueConstraint(columnNames = {"node_a_id", "node_b_id"})
})
public class EdgeBlock extends com.ainodes.platform.tenancy.WorkspaceOwned {

    @Id
    private String id;

    @Column(name = "node_a_id", nullable = false)
    private String nodeAId;

    @Column(name = "node_b_id", nullable = false)
    private String nodeBId;

    private LocalDateTime createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = LocalDateTime.now();
    }

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getNodeAId() { return nodeAId; }
    public void setNodeAId(String nodeAId) { this.nodeAId = nodeAId; }
    public String getNodeBId() { return nodeBId; }
    public void setNodeBId(String nodeBId) { this.nodeBId = nodeBId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
