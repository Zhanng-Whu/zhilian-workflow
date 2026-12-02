package com.ainodes.modules.integration.xiaohongshu.infrastructure.persistence;

import com.ainodes.modules.integration.xiaohongshu.domain.*;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface XiaohongshuCacheEntryRepository extends JpaRepository<XiaohongshuCacheEntry, String> {
    Optional<XiaohongshuCacheEntry> findFirstByNodeIdAndStatusAndPriorityGreaterThanEqualOrderByRequestedAtAscPriorityDescIdAsc(
        String nodeId, XiaohongshuSyncStatus status, int priority);
    Optional<XiaohongshuCacheEntry> findFirstByNodeIdAndStatusAndPriorityLessThanOrderByRequestedAtAscPriorityDescIdAsc(
        String nodeId, XiaohongshuSyncStatus status, int priority);
    Optional<XiaohongshuCacheEntry> findByNodeIdAndCacheTypeAndCacheKey(
        String nodeId, XiaohongshuCacheType cacheType, String cacheKey);
    Optional<XiaohongshuCacheEntry> findFirstByStatusOrderByPriorityDescRequestedAtAsc(
        XiaohongshuSyncStatus status);
    Optional<XiaohongshuCacheEntry> findFirstByCacheTypeAndStatusOrderByPriorityDescRequestedAtAsc(
        XiaohongshuCacheType cacheType, XiaohongshuSyncStatus status);
    Optional<XiaohongshuCacheEntry> findFirstByCacheTypeAndStatusAndNextRefreshAtBeforeOrderByNextRefreshAtAsc(
        XiaohongshuCacheType cacheType, XiaohongshuSyncStatus status, LocalDateTime now);
    Optional<XiaohongshuCacheEntry> findFirstByNodeIdAndCacheTypeAndStatusOrderByPriorityDescRequestedAtAsc(
        String nodeId, XiaohongshuCacheType cacheType, XiaohongshuSyncStatus status);
    Optional<XiaohongshuCacheEntry> findFirstByNodeIdAndCacheTypeAndStatusAndNextRefreshAtBeforeOrderByNextRefreshAtAsc(
        String nodeId, XiaohongshuCacheType cacheType, XiaohongshuSyncStatus status, LocalDateTime now);
    List<XiaohongshuCacheEntry> findAllByNodeIdAndStatus(String nodeId, XiaohongshuSyncStatus status);
    List<XiaohongshuCacheEntry> findAllByNodeIdAndStatusAndRetryPendingTrueAndNextRefreshAtLessThanEqual(String nodeId, XiaohongshuSyncStatus status, LocalDateTime now);
    List<XiaohongshuCacheEntry> findAllByStatus(XiaohongshuSyncStatus status);
    @org.springframework.transaction.annotation.Transactional
    void deleteAllByNodeId(String nodeId);
}
