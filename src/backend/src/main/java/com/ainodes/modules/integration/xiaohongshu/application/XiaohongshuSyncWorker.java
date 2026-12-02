package com.ainodes.modules.integration.xiaohongshu.application;

import com.ainodes.modules.integration.xiaohongshu.domain.*;
import com.ainodes.modules.identity.application.WorkspaceAccessService;
import com.ainodes.platform.tenancy.WorkspaceContext;
import com.fasterxml.jackson.databind.*;
import jakarta.annotation.PreDestroy;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.*;
import java.time.LocalDateTime;
import java.util.concurrent.*;

/** Each node has its own queue and browser. Every run reinstates its organization scope. */
@Component
public class XiaohongshuSyncWorker {
    private static final Logger log = LoggerFactory.getLogger(XiaohongshuSyncWorker.class);
    private final XiaohongshuCacheService cache;
    private final XiaohongshuService xiaohongshu;
    private final WorkspaceAccessService spaces;
    private final ObjectMapper mapper;
    private final com.ainodes.modules.integration.infrastructure.persistence.IntegrationConnectionRepository connections;
    private final ExecutorService workers;
    private final Set<String> active = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> nextCall = new ConcurrentHashMap<>();
    private final Map<String, Integer> bursts = new ConcurrentHashMap<>();
    private final int gapMillis;
    private final Map<String, Long> lastDispatch = new ConcurrentHashMap<>();
    private long dispatchSequence;
    private record Candidate(String workspace, String connection, String node) {}

    public XiaohongshuSyncWorker(XiaohongshuCacheService cache, XiaohongshuService xiaohongshu,
            WorkspaceAccessService spaces, ObjectMapper mapper,
            com.ainodes.modules.integration.infrastructure.persistence.IntegrationConnectionRepository connections,
            @Value("${xiaohongshu.max-concurrent-connections:4}") int parallelism,
            @Value("${xiaohongshu.connection-gap-ms:3000}") int gapMillis) {
        this.cache = cache; this.xiaohongshu = xiaohongshu; this.spaces = spaces; this.mapper = mapper;
        this.gapMillis = Math.max(0, gapMillis); this.connections = connections;
        this.workers = new ThreadPoolExecutor(Math.max(1, parallelism), Math.max(1, parallelism), 60L,
            TimeUnit.SECONDS, new SynchronousQueue<>(), r -> { Thread t = new Thread(r, "xhs-connection-sync"); t.setDaemon(true); return t; }, new ThreadPoolExecutor.AbortPolicy());
    }

    @Scheduled(fixedDelayString = "${xiaohongshu.sync-poll-ms:250}")
    public synchronized void tick() {
        List<Candidate> candidates = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();
        for (String workspaceId : spaces.listActiveWorkspaceIds()) {
            try {
                WorkspaceContext.run(workspaceId, () -> connections.findSyncCandidates(workspaceId, now, now.minusHours(1))
                    .forEach(c -> candidates.add(new Candidate(workspaceId, c.getId(), c.getNodeId()))));
            } catch (Exception e) { log.warn("小红书待办读取失败，稍后重试: {}", workspaceId); }
        }
        // A free worker takes the least recently dispatched ready connection.
        // Do not hide up to 100 stale/no-op jobs in an executor queue ahead of it.
        candidates.sort(Comparator.comparingLong(c -> lastDispatch.getOrDefault(c.connection(), 0L)));
        for (Candidate candidate : candidates) {
            String key = candidate.connection(), nodeId = candidate.node();
            if (!active.add(key)) continue;
            try {
                workers.execute(() -> {
                    try { WorkspaceContext.run(candidate.workspace(), () -> xiaohongshu.tryWithConnectionLock(nodeId, () -> cycle(key, nodeId))); }
                    catch (Exception e) { log.warn("小红书节点 {} 同步失败: {}", nodeId, e.getMessage()); }
                    finally { active.remove(key); }
                });
                lastDispatch.put(key, ++dispatchSequence);
            } catch (RejectedExecutionException e) { active.remove(key); break; }
        }
    }

    private void cycle(String key, String nodeId) {
        // Claim and recovery happen inside the same cross-replica connection lock as the read.
        // A second replica cannot claim again before the first finishes its remote request.
        // A peer may crash after this process has already run this connection.
        // Owning the cross-replica lock proves no other reader still owns SYNCING work.
        cache.recoverInterruptedWork(nodeId);
        cache.activateRetries(nodeId);
        boolean backgroundDue = System.currentTimeMillis() >= nextCall.getOrDefault(key, 0L);
        boolean background = backgroundDue && bursts.getOrDefault(key, 0) >= 3;
        XiaohongshuCacheEntry entry = background ? cache.claimBackground(nodeId) : cache.claimInteractive(nodeId);
        if (entry == null) {
            if (background) { entry = cache.claimInteractive(nodeId); background = false; }
            else if (backgroundDue) { entry = cache.claimBackground(nodeId); background = true; }
        }
        if (entry == null) return;
        bursts.put(key, background ? 0 : bursts.getOrDefault(key, 0) + 1);
        try {
            var connection = xiaohongshu.ensureConnection(nodeId);
            if (!Objects.equals(connection.getId(), entry.getConnectionId()) || connection.getAccountGeneration() != entry.getAccountGeneration()) return;
            cache.markRemoteStarted(entry.getId());
            JsonNode payload = switch (entry.getCacheType()) {
                case STATUS -> {
                    Map<String, Object> status = xiaohongshu.refreshStatus(nodeId);
                    if ("ERROR".equals(status.get("authStatus")) || status.get("lastError") != null && !status.get("lastError").toString().isBlank()) throw Boolean.TRUE.equals(status.get("retryableFailure"))
                        ? new XiaohongshuReadFailurePolicy.TransientReadFailure(Objects.toString(status.get("lastError"), "登录状态同步失败"))
                        : new IllegalStateException(Objects.toString(status.get("lastError"), "登录状态同步失败"));
                    yield mapper.valueToTree(status);
                }
                case PROFILE -> xiaohongshu.myProfile(nodeId);
                case SEARCH -> searchPayload(entry);
                case NOTE_DETAIL -> xiaohongshu.getNote(nodeId, entry.getCacheKey(), false);
                case NOTE_COMMENTS -> xiaohongshu.comments(nodeId, entry.getCacheKey());
            };
            cache.complete(entry.getId(), payload);
        } catch (Exception e) { cache.fail(entry.getId(), e); }
        finally { nextCall.put(key, System.currentTimeMillis() + gapMillis); }
    }
    private JsonNode searchPayload(XiaohongshuCacheEntry entry) {
        try {
            JsonNode request = mapper.readTree(entry.getRequestJson());
            Map<String, Object> filters = mapper.convertValue(request.path("filters"), new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
            return mapper.valueToTree(xiaohongshu.search(entry.getNodeId(), request.path("keyword").asText(), filters));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalArgumentException("搜索任务参数已失效，请重新搜索", e); }
    }
    @PreDestroy public void stop() { workers.shutdownNow(); }
}
