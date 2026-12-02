package com.ainodes.modules.scheduling.infrastructure.persistence;

import com.ainodes.modules.scheduling.domain.MemoryFact;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface MemoryFactRepository extends JpaRepository<MemoryFact, String> {
    List<MemoryFact> findTop50ByWorkspaceIdAndNodeIdOrderByUpdatedAtDescIdDesc(String workspaceId, String nodeId);
    List<MemoryFact> findByNodeIdOrderByUpdatedAtDesc(String nodeId);
    List<MemoryFact> findByNodeIdAndTaskIdOrderByUpdatedAtDesc(String nodeId, String taskId);
    List<MemoryFact> findByNodeIdAndTaskIdIsNullOrderByUpdatedAtDesc(String nodeId);
    Optional<MemoryFact> findByNodeIdAndSourceMessageIdAndFactType(String nodeId, String sourceMessageId, String factType);
    void deleteByNodeId(String nodeId);

    @Query("""
        SELECT f FROM MemoryFact f
        WHERE f.nodeId = :nodeId
          AND (:taskId IS NULL OR f.taskId = :taskId)
          AND LOWER(f.content) LIKE LOWER(CONCAT('%', :query, '%'))
        ORDER BY f.weight DESC, f.updatedAt DESC
    """)
    List<MemoryFact> searchRelevant(@Param("nodeId") String nodeId,
                                     @Param("taskId") String taskId,
                                     @Param("query") String query);

    @Query("""
        SELECT f FROM MemoryFact f
        WHERE f.nodeId = :nodeId
          AND ((:taskId IS NULL AND f.taskId IS NULL)
               OR (:taskId IS NOT NULL AND (f.taskId = :taskId OR f.taskId IS NULL)))
          AND LOWER(f.content) LIKE LOWER(CONCAT('%', :query, '%'))
        ORDER BY f.weight DESC, f.updatedAt DESC
    """)
    List<MemoryFact> searchRelevantInScope(@Param("nodeId") String nodeId,
                                            @Param("taskId") String taskId,
                                            @Param("query") String query);
}
