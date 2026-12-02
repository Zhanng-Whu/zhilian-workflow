package com.ainodes.modules.integration.xiaohongshu.infrastructure.persistence;
import com.ainodes.modules.integration.xiaohongshu.domain.XiaohongshuReplyDraft;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
public interface XiaohongshuReplyDraftRepository extends JpaRepository<XiaohongshuReplyDraft, String> {
    List<XiaohongshuReplyDraft> findAllByStatus(com.ainodes.modules.publication.domain.PublicationStatus status);
    List<XiaohongshuReplyDraft> findByIntegrationNodeIdOrderByCreatedAtDesc(String integrationNodeId, org.springframework.data.domain.Pageable pageable);
}
