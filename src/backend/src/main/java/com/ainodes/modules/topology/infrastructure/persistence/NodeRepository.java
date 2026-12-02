package com.ainodes.modules.topology.infrastructure.persistence;

import com.ainodes.modules.topology.domain.Node;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;

public interface NodeRepository extends JpaRepository<Node, String> {
    Optional<Node> findByName(String name);
}
