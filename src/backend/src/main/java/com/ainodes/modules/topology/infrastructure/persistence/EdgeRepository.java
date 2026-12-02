package com.ainodes.modules.topology.infrastructure.persistence;

import com.ainodes.modules.topology.domain.Edge;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;

public interface EdgeRepository extends JpaRepository<Edge, String> {
    List<Edge> findBySourceNodeIdOrTargetNodeId(String sourceNodeId, String targetNodeId);

    @Query("SELECT e FROM Edge e WHERE (e.sourceNodeId = :a AND e.targetNodeId = :b) OR (e.sourceNodeId = :b AND e.targetNodeId = :a)")
    List<Edge> findBetweenNodes(@Param("a") String nodeA, @Param("b") String nodeB);

    @Query("DELETE FROM Edge e WHERE e.sourceNodeId = :nodeId OR e.targetNodeId = :nodeId")
    void deleteByNodeId(@Param("nodeId") String nodeId);
}
