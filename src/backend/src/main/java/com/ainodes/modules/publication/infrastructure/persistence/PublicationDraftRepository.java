package com.ainodes.modules.publication.infrastructure.persistence;
import com.ainodes.modules.publication.domain.PublicationDraft;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
public interface PublicationDraftRepository extends JpaRepository<PublicationDraft, String> {
    List<PublicationDraft> findAllByStatus(com.ainodes.modules.publication.domain.PublicationStatus status);
    List<PublicationDraft> findByIntegrationNodeIdOrderByCreatedAtDesc(String integrationNodeId, org.springframework.data.domain.Pageable pageable);
}
