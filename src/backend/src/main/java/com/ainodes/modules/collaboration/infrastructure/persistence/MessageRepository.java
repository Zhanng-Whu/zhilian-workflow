package com.ainodes.modules.collaboration.infrastructure.persistence;

import com.ainodes.modules.collaboration.domain.Message;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface MessageRepository extends JpaRepository<Message, String> {
    java.util.List<Message> findByWorkspaceIdAndIdIn(String workspaceId, java.util.Collection<String> ids);

    @org.springframework.data.jpa.repository.Query("select m.taskId from Message m where m.id=:id")
    java.util.Optional<String> findTaskIdByMessageId(@org.springframework.data.repository.query.Param("id") String id);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from Message m where m.id = :id")
    java.util.Optional<Message> lockById(@Param("id") String id);

    @Query("SELECT m FROM Message m WHERE m.fromNodeId = :nodeId OR m.toNodeId = :nodeId ORDER BY m.createdAt ASC")
    List<Message> findByNodeIdOrderByCreatedAt(@Param("nodeId") String nodeId);

    @Query("SELECT m FROM Message m WHERE (m.fromNodeId = :a AND m.toNodeId = :b) OR (m.fromNodeId = :b AND m.toNodeId = :a) ORDER BY m.createdAt ASC")
    List<Message> findBetweenNodes(@Param("a") String nodeA, @Param("b") String nodeB);

    List<Message> findByToNodeIdAndProcessedFalseOrderByCreatedAtAsc(String toNodeId);

    List<Message> findByToNodeIdAndProcessedFalseOrderByCreatedAtDesc(String toNodeId);

    List<Message> findByToNodeIdAndProcessedFalseAndExecutionRequiredTrueOrderByCreatedAtAsc(String toNodeId);

    List<Message> findByToNodeIdAndProcessedFalseAndExecutionRequiredTrueOrderByCreatedAtDesc(String toNodeId);

    boolean existsByToNodeIdAndProcessedFalseAndExecutionRequiredTrue(String toNodeId);

    boolean existsByToNodeIdAndProcessedFalse(String toNodeId);

    List<Message> findByTaskIdOrderByCreatedAtAsc(String taskId);

    List<Message> findByToNodeIdAndTaskIdAndProcessedFalseOrderByCreatedAtAsc(String toNodeId, String taskId);

    List<Message> findByToNodeIdAndTaskIdAndProcessedFalseAndExecutionRequiredTrueOrderByCreatedAtAsc(
        String toNodeId, String taskId);

    long countByTaskId(String taskId);

    void deleteByFromNodeIdOrToNodeId(String fromNodeId, String toNodeId);
}
