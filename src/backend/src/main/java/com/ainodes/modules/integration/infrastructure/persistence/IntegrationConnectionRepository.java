package com.ainodes.modules.integration.infrastructure.persistence;

import com.ainodes.modules.integration.domain.IntegrationConnection;
import com.ainodes.modules.topology.domain.IntegrationProvider;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface IntegrationConnectionRepository extends JpaRepository<IntegrationConnection, String> {
    Optional<IntegrationConnection> findByNodeId(String nodeId);
    List<IntegrationConnection> findAllByProvider(IntegrationProvider provider);

    /** Only dispatch connections with runnable or interrupted reads. Explicit
     * workspace predicates supplement RLS, including every cache subquery. */
    @org.springframework.data.jpa.repository.Query(value = """
        SELECT c.* FROM integration_connections c
        WHERE c.workspace_id = :workspace AND c.provider = 'XIAOHONGSHU' AND (
          EXISTS (SELECT 1 FROM xiaohongshu_cache_entries e
            WHERE e.workspace_id = c.workspace_id AND e.node_id = c.node_id AND (
              e.status IN ('PENDING', 'SYNCING') OR
              (e.status = 'ERROR' AND e.retry_pending = true AND e.next_refresh_at <= :now) OR
              (e.cache_type IN ('STATUS', 'PROFILE') AND e.status IN ('READY', 'ERROR')
                AND e.next_refresh_at < :now)))
          OR (c.auth_status IN ('AUTHENTICATED', 'QR_PENDING')
            AND (c.last_checked_at IS NULL OR c.last_checked_at < :stale)
            AND NOT EXISTS (SELECT 1 FROM xiaohongshu_cache_entries e
              WHERE e.workspace_id = c.workspace_id AND e.node_id = c.node_id AND e.cache_type = 'STATUS'))
        ) ORDER BY c.id
        """, nativeQuery = true)
    List<IntegrationConnection> findSyncCandidates(@org.springframework.data.repository.query.Param("workspace") String workspace,
        @org.springframework.data.repository.query.Param("now") java.time.LocalDateTime now,
        @org.springframework.data.repository.query.Param("stale") java.time.LocalDateTime stale);
}
