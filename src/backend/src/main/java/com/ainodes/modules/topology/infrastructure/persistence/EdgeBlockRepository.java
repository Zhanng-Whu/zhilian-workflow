package com.ainodes.modules.topology.infrastructure.persistence;

import com.ainodes.modules.topology.domain.EdgeBlock;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface EdgeBlockRepository extends JpaRepository<EdgeBlock, String> {
    Optional<EdgeBlock> findByNodeAIdAndNodeBId(String nodeAId, String nodeBId);
    void deleteByNodeAIdAndNodeBId(String nodeAId, String nodeBId);
    void deleteByNodeAIdOrNodeBId(String nodeAId, String nodeBId);
}
