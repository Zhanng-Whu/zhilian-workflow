package com.ainodes.modules.integration.xiaohongshu.application;

import com.ainodes.modules.integration.domain.*;
import com.ainodes.modules.integration.infrastructure.persistence.IntegrationConnectionRepository;
import com.ainodes.modules.integration.xiaohongshu.domain.*;
import com.ainodes.modules.integration.xiaohongshu.infrastructure.persistence.XiaohongshuCacheEntryRepository;
import com.ainodes.modules.topology.domain.IntegrationProvider;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import com.ainodes.platform.tenancy.WorkspaceContext;
import com.ainodes.platform.realtime.WebSocketService;

@Service
public class XiaohongshuCacheService {
    public static final String DEFAULT_KEY = "default";
    public static final int INTERACTIVE_PRIORITY = 70;
    private static final Duration STATUS_FALLBACK_TTL = Duration.ofMinutes(60);

    private final XiaohongshuCacheEntryRepository entries;
    private final IntegrationConnectionRepository connections;
    private final XiaohongshuService xiaohongshu;
    private final ObjectMapper objectMapper;
    private final WebSocketService realtime;

    public XiaohongshuCacheService(XiaohongshuCacheEntryRepository entries,
                                   IntegrationConnectionRepository connections,
                                   XiaohongshuService xiaohongshu,
                                   ObjectMapper objectMapper, WebSocketService realtime) {
        this.entries = entries;
        this.connections = connections;
        this.xiaohongshu = xiaohongshu;
        this.objectMapper = objectMapper; this.realtime = realtime;
    }

    public Map<String, Object> status(String nodeId, boolean forceRefresh) {
        IntegrationConnection connection = xiaohongshu.ensureConnection(nodeId);
        XiaohongshuCacheEntry entry = find(nodeId, XiaohongshuCacheType.STATUS, DEFAULT_KEY).orElse(null);
        boolean stale = entry != null ? isStale(entry) : connection.getLastCheckedAt() == null
            || connection.getLastCheckedAt().isBefore(LocalDateTime.now().minus(STATUS_FALLBACK_TTL));
        boolean qrRefreshDue = connection.getAuthStatus() == IntegrationAuthStatus.QR_PENDING
            && (entry == null || entry.getSyncedAt() == null
                || entry.getSyncedAt().isBefore(LocalDateTime.now().minusSeconds(15)));
        if (forceRefresh || stale || connection.getAuthStatus() == IntegrationAuthStatus.UNKNOWN
                || qrRefreshDue) {
            entry = request(nodeId, XiaohongshuCacheType.STATUS, DEFAULT_KEY, 80,
                forceRefresh || (entry == null || entry.getStatus() != XiaohongshuSyncStatus.ERROR)
                    && (connection.getAuthStatus() == IntegrationAuthStatus.UNKNOWN || qrRefreshDue));
        }
        Map<String, Object> response = new LinkedHashMap<>(xiaohongshu.currentStatus(nodeId));
        addSyncMetadata(response, entry, stale);
        return response;
    }

    public JsonNode profile(String nodeId, boolean forceRefresh) {
        xiaohongshu.assertXiaohongshuNode(nodeId);
        XiaohongshuCacheEntry entry = request(nodeId, XiaohongshuCacheType.PROFILE,
            DEFAULT_KEY, forceRefresh ? 90 : 70, forceRefresh);
        ObjectNode response = payloadObject(entry);
        if (!response.has("notes")) response.set("notes", JsonNodeFactory.instance.arrayNode());
        addSyncMetadata(response, entry);
        return response;
    }

    public Map<String, Object> search(String nodeId, String keyword, boolean forceRefresh) {
        return search(nodeId, keyword, Map.of(), forceRefresh);
    }

    public Map<String, Object> search(String nodeId, String keyword, Map<String, Object> filters, boolean forceRefresh) {
        xiaohongshu.assertXiaohongshuNode(nodeId);
        String normalized = normalizeKeyword(keyword);
        if (normalized.isBlank() || normalized.length() > 200) throw new IllegalArgumentException("搜索关键词须为 1–200 字符");
        Map<String, Object> safeFilters = new TreeMap<>(filters == null ? Map.of() : filters);
        if (safeFilters.size() > 12 || safeFilters.entrySet().stream().anyMatch(e -> e.getKey().length() > 100 || !(e.getValue() instanceof String value) || value.length() > 200))
            throw new IllegalArgumentException("搜索筛选项须为最多 12 个字符串参数");
        String requestJson;
        String key;
        try {
            requestJson = objectMapper.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                .writeValueAsString(Map.of("keyword", normalized, "filters", safeFilters));
            key = "search:" + HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(requestJson.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalArgumentException("搜索参数无法序列化", e); }
        XiaohongshuCacheEntry entry = request(nodeId, XiaohongshuCacheType.SEARCH, key, 90, forceRefresh, requestJson);
        JsonNode payload = payload(entry);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("items", payload != null && payload.isArray() ? payload : JsonNodeFactory.instance.arrayNode());
        response.put("keyword", normalized); response.put("filters", safeFilters);
        response.put("paginationSupported", false);
        addSyncMetadata(response, entry, isStale(entry));
        return response;
    }

    public Map<String, Object> note(String nodeId, String noteRef, boolean forceRefresh) {
        xiaohongshu.assertXiaohongshuNode(nodeId);
        if (noteRef == null || noteRef.isBlank()) throw new RuntimeException("笔记引用不能为空");
        XiaohongshuCacheEntry entry = request(nodeId, XiaohongshuCacheType.NOTE_DETAIL,
            noteRef.trim(), 100, forceRefresh);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("data", payload(entry));
        addSyncMetadata(response, entry, isStale(entry));
        return response;
    }

    @Transactional
    public synchronized XiaohongshuCacheEntry claimInteractive(String nodeId) {
        // Request origin, not resource type, decides whether this is interactive.
        // FIFO prevents a stream of newer detail reads starving an older search.
        return claim(entries.findFirstByNodeIdAndStatusAndPriorityGreaterThanEqualOrderByRequestedAtAscPriorityDescIdAsc(
            nodeId, XiaohongshuSyncStatus.PENDING, INTERACTIVE_PRIORITY));
    }

    public Map<String, Object> comments(String nodeId, String noteRef, boolean forceRefresh) {
        xiaohongshu.assertXiaohongshuNode(nodeId);
        if (noteRef == null || noteRef.isBlank() || noteRef.length() > 500)
            throw new IllegalArgumentException("笔记引用无效，请重新打开笔记");
        XiaohongshuCacheEntry entry = request(nodeId, XiaohongshuCacheType.NOTE_COMMENTS, noteRef.trim(), 90, forceRefresh);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("data", payload(entry)); addSyncMetadata(response, entry, isStale(entry));
        return response;
    }

    @Transactional
    public synchronized XiaohongshuCacheEntry claimBackground(String nodeId) {
        LocalDateTime now = LocalDateTime.now();
        activateDue(nodeId, XiaohongshuCacheType.STATUS, 30, now);
        activateDue(nodeId, XiaohongshuCacheType.PROFILE, 20, now);
        ensureAutomaticWork(nodeId, now);
        return claim(entries.findFirstByNodeIdAndStatusAndPriorityLessThanOrderByRequestedAtAscPriorityDescIdAsc(
            nodeId, XiaohongshuSyncStatus.PENDING, INTERACTIVE_PRIORITY));
    }

    private XiaohongshuCacheEntry claim(Optional<XiaohongshuCacheEntry> next) {
        if (next.isEmpty()) return null;
        XiaohongshuCacheEntry entry = next.orElseThrow();
        IntegrationConnection connection = xiaohongshu.ensureConnection(entry.getNodeId());
        if (!Objects.equals(entry.getConnectionId(), connection.getId()) || entry.getAccountGeneration() != connection.getAccountGeneration()) {
            entries.delete(entry); return null;
        }
        entry.setStatus(XiaohongshuSyncStatus.SYNCING);
        entry.setStartedAt(LocalDateTime.now());
        entry.setQueueMillis(entry.getRequestedAt() == null ? 0 : Math.max(0, Duration.between(entry.getRequestedAt(), entry.getStartedAt()).toMillis()));
        entry.setLastError(null);
        XiaohongshuCacheEntry saved = entries.save(entry); publish(saved); return saved;
    }

    @Transactional
    public synchronized void complete(String entryId, JsonNode payload) {
        XiaohongshuCacheEntry entry = entries.findById(entryId).orElse(null);
        if (entry == null) return;
        IntegrationConnection connection = xiaohongshu.ensureConnection(entry.getNodeId());
        if (!Objects.equals(entry.getConnectionId(), connection.getId()) || entry.getAccountGeneration() != connection.getAccountGeneration()) {
            entries.delete(entry); return;
        }
        try {
            entry.setPayloadJson(payload == null || payload.isNull() ? null : objectMapper.writeValueAsString(payload));
        } catch (Exception e) {
            throw new RuntimeException("小红书缓存序列化失败", e);
        }
        LocalDateTime now = LocalDateTime.now();
        entry.setRemoteMillis(entry.getStartedAt() == null ? 0 : Math.max(0, Duration.between(entry.getStartedAt(), now).toMillis()));
        entry.setStatus(XiaohongshuSyncStatus.READY);
        entry.setPriority(0);
        entry.setConsecutiveFailures(0); entry.setRetryPending(false);
        entry.setSyncedAt(now);
        entry.setNextRefreshAt(now.plus(randomTtl(entry.getCacheType())));
        entry.setLastError(null);
        entries.save(entry); publish(entry);
    }

    @Transactional
    public synchronized void fail(String entryId, String message) { failRead(entryId, message, false); }

    @Transactional
    public synchronized void fail(String entryId, Throwable error) {
        failRead(entryId, error.getMessage(), XiaohongshuReadFailurePolicy.retryable(error));
    }

    private void failRead(String entryId, String message, boolean retryable) {
        entries.findById(entryId).ifPresent(entry -> {
            LocalDateTime now=LocalDateTime.now();
            entry.setRemoteMillis(entry.getStartedAt() == null ? 0 : Math.max(0, Duration.between(entry.getStartedAt(), now).toMillis()));
            entry.setStatus(XiaohongshuSyncStatus.ERROR);
            entry.setConsecutiveFailures(Math.min(100,entry.getConsecutiveFailures()+1));
            long delay=retryable?XiaohongshuReadFailurePolicy.retrySeconds(entry.getConsecutiveFailures()):0;
            entry.setRetryPending(delay>0);
            if(delay==0) entry.setPriority(0);
            entry.setLastError(limit(message, 4000));
            entry.setNextRefreshAt(delay>0?now.plusSeconds(delay):now.plusMinutes(randomBetween(20,45)));
            entries.save(entry); publish(entry);
        });
    }

    @Transactional
    public void activateRetries(String nodeId) {
        LocalDateTime now=LocalDateTime.now();
        for(var entry:entries.findAllByNodeIdAndStatusAndRetryPendingTrueAndNextRefreshAtLessThanEqual(nodeId,XiaohongshuSyncStatus.ERROR,now)) {
            entry.setRetryPending(false);entry.setStatus(XiaohongshuSyncStatus.PENDING);entry.setRequestedAt(now);
            entry.setStartedAt(null);entry.setQueueMillis(null);entry.setRemoteMillis(null);
            entries.save(entry);publish(entry);
        }
    }

    @Transactional
    public void recoverInterruptedWork(String nodeId) {
        for (XiaohongshuCacheEntry candidate : entries.findAllByNodeIdAndStatus(nodeId, XiaohongshuSyncStatus.SYNCING)) {
            xiaohongshu.withConnectionLock(candidate.getNodeId(), () -> {
                entries.findById(candidate.getId()).filter(entry -> entry.getStatus() == XiaohongshuSyncStatus.SYNCING).ifPresent(entry -> {
                    entry.setStatus(XiaohongshuSyncStatus.PENDING);
                    if (entry.getRequestedAt() == null) entry.setRequestedAt(LocalDateTime.now());
                    entry.setStartedAt(null); entry.setQueueMillis(null); entry.setRemoteMillis(null);
                    entry.setLastError(null); entries.saveAndFlush(entry); publish(entry);
                });
                return null;
            });
        }
    }

    @Transactional
    public void markRemoteStarted(String id) {
        entries.findById(id).ifPresent(entry -> {
            entry.setStartedAt(LocalDateTime.now());
            entry.setQueueMillis(entry.getRequestedAt() == null ? 0 : Math.max(0, Duration.between(entry.getRequestedAt(), entry.getStartedAt()).toMillis()));
            entries.saveAndFlush(entry); publish(entry);
        });
    }

    @Transactional
    public synchronized void clear(String nodeId) { xiaohongshu.assertXiaohongshuNode(nodeId); entries.deleteAllByNodeId(nodeId); }

    private XiaohongshuCacheEntry request(String nodeId, XiaohongshuCacheType type, String key, int priority, boolean force) {
        return request(nodeId, type, key, priority, force, null);
    }
    private synchronized XiaohongshuCacheEntry request(String nodeId, XiaohongshuCacheType type,
                                                        String key, int priority, boolean force, String requestJson) {
        XiaohongshuCacheEntry entry = find(nodeId, type, key).orElseGet(() -> create(nodeId, type, key, priority, requestJson));
        IntegrationConnection connection = xiaohongshu.ensureConnection(nodeId);
        if (!Objects.equals(entry.getConnectionId(), connection.getId()) || entry.getAccountGeneration() != connection.getAccountGeneration()) {
            entries.delete(entry); entries.flush(); entry = create(nodeId, type, key, priority, requestJson);
        }
        boolean stale = isStale(entry);
        boolean retryDue = entry.getStatus() == XiaohongshuSyncStatus.ERROR
            && entry.getNextRefreshAt() != null
            && !entry.getNextRefreshAt().isAfter(LocalDateTime.now());
        boolean changed = requestJson != null && !Objects.equals(requestJson, entry.getRequestJson());
        if (changed) entry.setRequestJson(requestJson);
        if (force || stale || retryDue || (entry.getPayloadJson() == null
                && entry.getStatus() != XiaohongshuSyncStatus.SYNCING
                && entry.getStatus() != XiaohongshuSyncStatus.ERROR)) {
            if (entry.getStatus() != XiaohongshuSyncStatus.SYNCING && entry.getStatus() != XiaohongshuSyncStatus.PENDING) {
                entry.setStatus(XiaohongshuSyncStatus.PENDING);
                entry.setRetryPending(false); if(force) entry.setConsecutiveFailures(0);
                entry.setRequestedAt(LocalDateTime.now());
                entry.setStartedAt(null); entry.setQueueMillis(null); entry.setRemoteMillis(null);
                entry.setLastError(null);
                changed = true;
            }
        }
        if (entry.getStatus() == XiaohongshuSyncStatus.PENDING && entry.getPriority() < priority) {
            entry.setPriority(priority);
            changed = true;
        }
        return changed ? entries.save(entry) : entry;
    }

    private XiaohongshuCacheEntry create(String nodeId, XiaohongshuCacheType type, String key, int priority) {
        return create(nodeId, type, key, priority, null);
    }
    private XiaohongshuCacheEntry create(String nodeId, XiaohongshuCacheType type, String key, int priority, String requestJson) {
        XiaohongshuCacheEntry entry = new XiaohongshuCacheEntry();
        entry.setId(UUID.randomUUID().toString());
        entry.setNodeId(nodeId);
        IntegrationConnection connection = xiaohongshu.ensureConnection(nodeId);
        entry.setConnectionId(connection.getId()); entry.setAccountGeneration(connection.getAccountGeneration());
        entry.setCacheType(type);
        entry.setCacheKey(key); entry.setRequestJson(requestJson);
        entry.setStatus(XiaohongshuSyncStatus.PENDING);
        entry.setPriority(priority);
        entry.setRequestedAt(LocalDateTime.now());
        return entries.save(entry);
    }

    private Optional<XiaohongshuCacheEntry> find(String nodeId, XiaohongshuCacheType type, String key) {
        return entries.findByNodeIdAndCacheTypeAndCacheKey(nodeId, type, key);
    }

    private void activateDue(String nodeId, XiaohongshuCacheType type, int priority, LocalDateTime now) {
        // A transient failure must not permanently stop background login renewal.
        // ERROR keeps its persisted backoff; reads never retry it before that deadline.
        for (XiaohongshuSyncStatus status : List.of(XiaohongshuSyncStatus.READY, XiaohongshuSyncStatus.ERROR)) {
            entries.findFirstByNodeIdAndCacheTypeAndStatusAndNextRefreshAtBeforeOrderByNextRefreshAtAsc(
                nodeId, type, status, now).ifPresent(entry -> {
                entry.setStatus(XiaohongshuSyncStatus.PENDING);
                entry.setPriority(priority);
                entry.setRetryPending(false);
                entry.setRequestedAt(now);
                entry.setStartedAt(null); entry.setQueueMillis(null); entry.setRemoteMillis(null);
                entry.setLastError(null);
                entries.save(entry);
            });
        }
    }

    private void ensureAutomaticWork(String nodeId, LocalDateTime now) {
        for (IntegrationConnection connection : connections.findByNodeId(nodeId).stream().toList()) {
            if (connection.getAuthStatus() != IntegrationAuthStatus.AUTHENTICATED
                    && connection.getAuthStatus() != IntegrationAuthStatus.QR_PENDING) continue;
            boolean statusStale = connection.getLastCheckedAt() == null
                || connection.getLastCheckedAt().isBefore(now.minus(STATUS_FALLBACK_TTL));
            if (statusStale && find(connection.getNodeId(), XiaohongshuCacheType.STATUS, DEFAULT_KEY).isEmpty()) {
                create(connection.getNodeId(), XiaohongshuCacheType.STATUS, DEFAULT_KEY, 30);
            }
            // Full profile scraping is demand-driven. A newly authenticated node
            // must not occupy its browser before the user can start their first search.
        }
    }

    private JsonNode payload(XiaohongshuCacheEntry entry) {
        if (entry == null || entry.getPayloadJson() == null || entry.getPayloadJson().isBlank()) return null;
        try { return objectMapper.readTree(entry.getPayloadJson()); }
        catch (Exception e) { return null; }
    }

    private ObjectNode payloadObject(XiaohongshuCacheEntry entry) {
        JsonNode payload = payload(entry);
        return payload instanceof ObjectNode object ? object.deepCopy() : JsonNodeFactory.instance.objectNode();
    }

    private void addSyncMetadata(ObjectNode response, XiaohongshuCacheEntry entry) {
        Map<String, Object> metadata = new LinkedHashMap<>(); addSyncMetadata(metadata, entry, isStale(entry));
        response.setAll((ObjectNode) objectMapper.valueToTree(metadata));
        response.put("syncStatus", entry == null ? XiaohongshuSyncStatus.READY.name() : entry.getStatus().name());
        response.put("stale", isStale(entry));
        if (entry != null && entry.getSyncedAt() != null) response.put("lastSyncedAt", entry.getSyncedAt().toString());
        if (entry != null && entry.getLastError() != null) response.put("lastSyncError", entry.getLastError());
    }

    private void addSyncMetadata(Map<String, Object> response, XiaohongshuCacheEntry entry, boolean stale) {
        response.put("syncStatus", entry == null ? XiaohongshuSyncStatus.READY.name() : entry.getStatus().name());
        response.put("stale", stale);
        if (entry != null) {
            response.put("retryPending", entry.isRetryPending());
            response.put("consecutiveFailures", entry.getConsecutiveFailures());
            if(entry.isRetryPending()) response.put("retryAfterMillis", Math.max(0, Duration.between(LocalDateTime.now(),entry.getNextRefreshAt()).toMillis()));
            response.put("jobId", entry.getId()); response.put("queuedAt", entry.getRequestedAt());
            response.put("startedAt", entry.getStartedAt()); response.put("queueMillis", entry.getQueueMillis());
            response.put("remoteMillis", entry.getRemoteMillis()); response.put("connectionId", entry.getConnectionId());
            response.put("accountGeneration", entry.getAccountGeneration());
            response.put("lastSyncedAt", entry.getSyncedAt());
            response.put("lastSyncError", Objects.toString(entry.getLastError(), ""));
        }
    }

    private void publish(XiaohongshuCacheEntry entry) {
        Map<String, Object> metadata = new LinkedHashMap<>(); addSyncMetadata(metadata, entry, isStale(entry));
        metadata.put("nodeId", entry.getNodeId()); metadata.put("cacheType", entry.getCacheType().name());
        metadata.put("cacheKey", entry.getCacheKey());
        realtime.pushWorkspaceEvent("xiaohongshu/" + entry.getNodeId(), metadata);
    }

    private boolean isStale(XiaohongshuCacheEntry entry) {
        return entry != null && entry.getNextRefreshAt() != null
            && entry.getNextRefreshAt().isBefore(LocalDateTime.now());
    }

    private Duration randomTtl(XiaohongshuCacheType type) {
        return switch (type) {
            case STATUS -> Duration.ofMinutes(randomBetween(30, 60));
            case PROFILE -> Duration.ofMinutes(randomBetween(45, 75));
            case SEARCH -> Duration.ofMinutes(randomBetween(20, 40));
            case NOTE_DETAIL -> Duration.ofMinutes(randomBetween(180, 360));
            case NOTE_COMMENTS -> Duration.ofMinutes(randomBetween(5, 10));
        };
    }

    private long randomBetween(long minInclusive, long maxInclusive) {
        return ThreadLocalRandom.current().nextLong(minInclusive, maxInclusive + 1);
    }

    private String normalizeKeyword(String keyword) {
        return keyword == null ? "" : keyword.trim().replaceAll("\\s+", " ");
    }

    private String limit(String value, int max) {
        String text = Objects.toString(value, "同步失败");
        return text.length() <= max ? text : text.substring(0, max);
    }
}
