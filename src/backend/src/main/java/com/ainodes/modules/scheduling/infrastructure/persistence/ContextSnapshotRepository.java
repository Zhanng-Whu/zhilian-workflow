package com.ainodes.modules.scheduling.infrastructure.persistence;

import com.ainodes.modules.scheduling.domain.ContextSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ContextSnapshotRepository extends JpaRepository<ContextSnapshot, String> {
    interface Metadata {
        String getId(); String getNodeId(); String getTaskId(); String getRunId();
        int getMessageCount(); int getEstimatedTokens(); java.time.LocalDateTime getCreatedAt();
    }
    @org.springframework.data.jpa.repository.Query("""
        select s.id as id, s.nodeId as nodeId, s.taskId as taskId, s.runId as runId,
               s.messageCount as messageCount, s.estimatedTokens as estimatedTokens, s.createdAt as createdAt
        from ContextSnapshot s where s.workspaceId = :workspace and s.nodeId = :node
        order by s.createdAt desc nulls last, s.id desc
        """)
    List<Metadata> metadataForNode(@org.springframework.data.repository.query.Param("workspace") String workspace,
        @org.springframework.data.repository.query.Param("node") String node, org.springframework.data.domain.Pageable page);
    java.util.Optional<ContextSnapshot> findFirstByNodeIdOrderByCreatedAtDesc(String nodeId);
    java.util.Optional<ContextSnapshot> findFirstByNodeIdAndRunIdOrderByCreatedAtDesc(String nodeId, String runId);
    List<ContextSnapshot> findByNodeIdOrderByCreatedAtDesc(String nodeId);
    List<ContextSnapshot> findByTaskIdOrderByCreatedAtDesc(String taskId);
    void deleteByNodeId(String nodeId);
}
