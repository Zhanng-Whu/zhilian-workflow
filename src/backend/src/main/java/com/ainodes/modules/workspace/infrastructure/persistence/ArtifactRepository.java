package com.ainodes.modules.workspace.infrastructure.persistence;

import com.ainodes.modules.workspace.domain.Artifact;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface ArtifactRepository extends JpaRepository<Artifact, String> {
    List<Artifact> findByNodeId(String nodeId);
    Optional<Artifact> findByNodeIdAndFileName(String nodeId, String fileName);
    List<Artifact> findAllByNodeIdAndFileName(String nodeId, String fileName);
    void deleteByNodeId(String nodeId);
}
