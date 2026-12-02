package com.ainodes.platform.maintenance;

import com.ainodes.platform.configuration.DynamicRuntimeConfigService;
import com.ainodes.modules.scheduling.domain.ContextSnapshot;
import com.ainodes.modules.scheduling.domain.ExecutionRun;
import com.ainodes.modules.topology.domain.Node;
import com.ainodes.modules.identity.infrastructure.persistence.AuthSessionRepository;
import com.ainodes.modules.scheduling.infrastructure.persistence.ContextSnapshotRepository;
import com.ainodes.modules.scheduling.infrastructure.persistence.ExecutionRunRepository;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.List;

@Service
public class StorageMaintenanceService {

    private static final Logger log = LoggerFactory.getLogger(StorageMaintenanceService.class);

    private final AuthSessionRepository authSessionRepo;
    private final NodeRepository nodeRepo;
    private final ContextSnapshotRepository snapshotRepo;
    private final ExecutionRunRepository runRepo;
    private final DynamicRuntimeConfigService dynamicConfig;
    private final JdbcTemplate jdbc;

    @Value("${storage.outbox-retention-days:7}") private int outboxRetentionDays;
    @Value("${storage.consumed-event-retention-days:30}") private int consumedEventRetentionDays;

    public StorageMaintenanceService(AuthSessionRepository authSessionRepo,
                                     NodeRepository nodeRepo,
                                     ContextSnapshotRepository snapshotRepo,
                                     ExecutionRunRepository runRepo,
                                     DynamicRuntimeConfigService dynamicConfig,
                                     JdbcTemplate jdbc) {
        this.authSessionRepo = authSessionRepo;
        this.nodeRepo = nodeRepo;
        this.snapshotRepo = snapshotRepo;
        this.runRepo = runRepo;
        this.dynamicConfig = dynamicConfig;
        this.jdbc = jdbc;
    }

    @Scheduled(
        initialDelayString = "${storage.cleanup-initial-delay-ms:60000}",
        fixedDelayString = "${storage.cleanup-interval-ms:3600000}"
    )
    @Transactional
    @com.ainodes.platform.tenancy.WorkspaceScheduled
    public void cleanup() {
        long deletedSessions = authSessionRepo.deleteByRevokedTrue();
        deletedSessions += authSessionRepo.deleteByExpiresAtBefore(LocalDateTime.now());

        int deletedSnapshots = 0;
        int deletedRuns = 0;
        for (Node node : nodeRepo.findAll()) {
            List<ContextSnapshot> snapshots = snapshotRepo.findByNodeIdOrderByCreatedAtDesc(node.getId());
            int snapshotKeep = Math.max(0, dynamicConfig.current().maxSnapshotsPerNode());
            if (snapshots.size() > snapshotKeep) {
                List<ContextSnapshot> stale = snapshots.subList(snapshotKeep, snapshots.size());
                deletedSnapshots += stale.size();
                snapshotRepo.deleteAllInBatch(stale);
            }

            List<ExecutionRun> runs = runRepo.findByNodeIdOrderByStartedAtDesc(node.getId());
            int runKeep = Math.max(0, dynamicConfig.current().maxRunsPerNode());
            if (runs.size() > runKeep) {
                List<ExecutionRun> stale = runs.subList(runKeep, runs.size());
                deletedRuns += stale.size();
                runRepo.deleteAllInBatch(stale);
            }
        }

        int deletedOutbox = jdbc.update("""
            DELETE FROM outbox_events
            WHERE status='PUBLISHED'
              AND published_at < now() - (? * interval '1 day')
              AND EXISTS (
                  SELECT 1 FROM consumed_execution_events consumed
                  WHERE consumed.event_id=outbox_events.id AND consumed.status='COMPLETED'
              )
            """, Math.max(1, outboxRetentionDays));
        int deletedConsumed = jdbc.update("""
            DELETE FROM consumed_execution_events
            WHERE status='COMPLETED' AND updated_at < now() - (? * interval '1 day')
            """, Math.max(1, consumedEventRetentionDays));

        if (deletedSessions + deletedSnapshots + deletedRuns + deletedOutbox + deletedConsumed > 0) {
            log.info("存储清理完成: sessions={}, snapshots={}, runs={}, outbox={}, consumedEvents={}",
                deletedSessions, deletedSnapshots, deletedRuns, deletedOutbox, deletedConsumed);
        }
    }
}
