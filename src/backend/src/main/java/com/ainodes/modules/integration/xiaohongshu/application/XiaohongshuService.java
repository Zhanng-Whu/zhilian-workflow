package com.ainodes.modules.integration.xiaohongshu.application;

import com.ainodes.modules.integration.domain.*;
import com.ainodes.modules.integration.infrastructure.persistence.IntegrationConnectionRepository;
import com.ainodes.modules.integration.xiaohongshu.infrastructure.XiaohongshuMcpClient;
import com.ainodes.modules.topology.domain.*;
import com.ainodes.modules.topology.infrastructure.persistence.NodeRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import org.springframework.stereotype.Service;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import java.util.concurrent.ConcurrentHashMap;
import com.ainodes.platform.tenancy.WorkspaceContext;
import com.ainodes.modules.integration.xiaohongshu.infrastructure.persistence.XiaohongshuCacheEntryRepository;

@Service
public class XiaohongshuService {
    private static final Duration AUTH_STATUS_TTL = Duration.ofMinutes(30);
    @org.springframework.beans.factory.annotation.Autowired
    private com.ainodes.modules.identity.application.AuditService audit;
    private final NodeRepository nodeRepo;
    private final IntegrationConnectionRepository connectionRepo;
    private final XiaohongshuMcpClient client;
    private final XiaohongshuReferenceService references;
    private final Map<String, ReentrantLock> connectionLocks = new ConcurrentHashMap<>();
    private final XiaohongshuCacheEntryRepository cacheEntries;
    private final com.ainodes.modules.identity.application.WorkspaceAccessService access;
    private final javax.sql.DataSource dataSource;

    public XiaohongshuService(NodeRepository nodeRepo, IntegrationConnectionRepository connectionRepo,
                              XiaohongshuMcpClient client, XiaohongshuReferenceService references, XiaohongshuCacheEntryRepository cacheEntries, com.ainodes.modules.identity.application.WorkspaceAccessService access, javax.sql.DataSource dataSource) {
        this.nodeRepo = nodeRepo; this.connectionRepo = connectionRepo; this.client = client; this.references = references; this.cacheEntries = cacheEntries; this.access = access; this.dataSource = dataSource;
    }

    public synchronized IntegrationConnection ensureConnection(String nodeId) {
        assertXiaohongshuNode(nodeId);
        return connectionRepo.findByNodeId(nodeId).orElseGet(() -> {
            IntegrationConnection value = new IntegrationConnection();
            value.setId(UUID.randomUUID().toString()); value.setNodeId(nodeId);
            value.setProvider(IntegrationProvider.XIAOHONGSHU);
            value.setAuthStatus(IntegrationAuthStatus.UNKNOWN);
            return connectionRepo.save(value);
        });
    }

    public Map<String, Object> currentStatus(String nodeId) {
        return statusMap(ensureConnection(nodeId));
    }

    public Map<String, Object> refreshStatus(String nodeId) {
        return withConnectionLock(nodeId, () -> {
            IntegrationConnection connection = ensureConnection(nodeId);
            JsonNode result;
            try {
                result = client.call(connection, "check_login_status", Map.of());
            } catch (Exception e) {
                // Transport/storage failure does not prove that a valid login expired.
                if (isAuthenticationError(e)) connection.setAuthStatus(expiredStatus(connection));
                else if (connection.getAuthStatus() != IntegrationAuthStatus.AUTHENTICATED
                        && connection.getAuthStatus() != IntegrationAuthStatus.QR_PENDING)
                    connection.setAuthStatus(IntegrationAuthStatus.ERROR);
                connection.setLastError(e.getMessage());
                connectionRepo.save(connection);
                Map<String,Object> failed=statusMap(connection);
                failed.put("retryableFailure",XiaohongshuReadFailurePolicy.retryable(e));
                return failed;
            }

            LoginStatusEvidence.Verdict evidence = LoginStatusEvidence.read(result);
            if (evidence == LoginStatusEvidence.Verdict.UNKNOWN) {
                // Retain the last confirmed state and identity, but do not renew
                // its timestamp or allow this response to authorize a write.
                if (connection.getAuthStatus() != IntegrationAuthStatus.AUTHENTICATED
                        && connection.getAuthStatus() != IntegrationAuthStatus.QR_PENDING)
                    connection.setAuthStatus(IntegrationAuthStatus.ERROR);
                connection.setLastError("暂时无法确认登录状态，连接器返回了无法识别或不一致的结果，请刷新状态重试");
                connectionRepo.save(connection);
                return statusMap(connection);
            }
            String text = result.path("text").asText(result.toString());
            boolean loggedIn = evidence == LoginStatusEvidence.Verdict.AUTHENTICATED;
            IntegrationAuthStatus nextStatus = loggedIn ? IntegrationAuthStatus.AUTHENTICATED
                : connection.getAuthStatus() == IntegrationAuthStatus.QR_PENDING
                    ? IntegrationAuthStatus.QR_PENDING : expiredStatus(connection);
            connection.setAuthStatus(nextStatus);
            connection.setLastCheckedAt(LocalDateTime.now()); connection.setLastError(null);
            if (loggedIn) {
                String accountName = result.path("username").asText(lineValue(text, "用户名:"));
                if (!accountName.isBlank()) connection.setExternalAccountName(accountName);
                connection.setLastAuthenticatedAt(LocalDateTime.now());
                String identity = firstText(result, "user_id", "userId", "account_id");
                if (identity.isBlank()) {
                    try {
                        JsonNode profile = client.call(connection, "get_my_profile", Map.of("tab", "note"));
                        JsonNode user = profile.has("userInfo") ? profile.path("userInfo") : profile.has("user_info") ? profile.path("user_info") : profile.path("user");
                        identity = firstText(user, "userId", "user_id", "id");
                        if (identity.isBlank()) identity = firstText(profile, "user_id", "userId");
                    } catch (Exception ignored) { /* Read status can succeed without publishable identity. */ }
                }
                if (!identity.isBlank()) {
                    if (connection.getExternalAccountId() != null && !connection.getExternalAccountId().equals(identity)) {
                        connection.setAccountGeneration(connection.getAccountGeneration() + 1);
                        cacheEntries.deleteAllByNodeId(nodeId);
                    }
                    connection.setExternalAccountId(identity);
                } else connection.setExternalAccountId(null);
            }
            connectionRepo.save(connection);
            return statusMap(connection);
        });
    }

    public Map<String, Object> loginQrCode(String nodeId) {
        assertOperator(nodeId, WorkspaceContext.accountId());
        return withConnectionLock(nodeId, () -> loginQrCodeLocked(nodeId));
    }

    public Map<String, Object> resetLogin(String nodeId) {
        assertOperator(nodeId, WorkspaceContext.accountId());
        return withConnectionLock(nodeId, () -> {
            IntegrationConnection connection = ensureConnection(nodeId);
            // Invalidate first: a failed cookie reset must not leave old drafts publishable.
            connection.setAccountGeneration(connection.getAccountGeneration() + 1);
            connection.setAuthStatus(IntegrationAuthStatus.NOT_AUTHENTICATED);
            connection.setExternalAccountId(null); connection.setExternalAccountName(null);
            connection.setLastCheckedAt(LocalDateTime.now()); connection.setLastError(null);
            connectionRepo.saveAndFlush(connection);
            cacheEntries.deleteAllByNodeId(nodeId);
            audit.recordOrganization(WorkspaceContext.requireWorkspaceId(), WorkspaceContext.accountId(), "INTEGRATION_LOGIN_RESET", "integration", connection.getId(), Map.of("nodeId", nodeId, "generation", connection.getAccountGeneration()));
            client.call(connection, "delete_cookies", Map.of());
            client.resetSession(connection);
            return loginQrCodeLocked(nodeId);
        });
    }

    public List<Map<String, Object>> search(String nodeId, String keyword, Map<String, Object> filters) {
        return withConnectionLock(nodeId, () -> searchLocked(nodeId, keyword, filters));
    }

    private List<Map<String, Object>> searchLocked(String nodeId, String keyword, Map<String, Object> filters) {
        Map<String, Object> arguments = new LinkedHashMap<>(); arguments.put("keyword", keyword);
        if (filters != null && !filters.isEmpty()) arguments.put("filters", filters);
        JsonNode feeds = callAuthenticated(nodeId, "search_feeds", arguments).path("feeds");
        List<Map<String, Object>> results = new ArrayList<>();
        if (!feeds.isArray()) throw new IllegalStateException("小红书搜索返回格式不符合 feeds 数组契约，请检查实例工具版本；这不是空搜索结果");
        List<JsonNode> readable = referenceFeeds(feeds);
        List<String> refs = storeReferences(nodeId, readable);
        for (int index = 0; index < readable.size(); index++) {
            JsonNode feed = readable.get(index);
            JsonNode card = feed.path("noteCard");
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("noteRef", refs.get(index));
            item.put("title", firstText(card, "displayTitle", "title"));
            item.put("author", firstText(card.path("user"), "nickname", "nickName"));
            item.put("type", feed.path("modelType").asText("normal"));
            item.put("likedCount", firstText(card.path("interactInfo"), "likedCount", "likeCount"));
            JsonNode cover = card.path("cover");
            item.put("coverUrl", firstText(cover, "urlPre", "urlDefault", "url"));
            results.add(item);
        }
        return results;
    }

    public JsonNode getNote(String nodeId, String noteRef, boolean includeComments) {
        return withConnectionLock(nodeId, () -> {
            Map<String, String> ref = references.resolve(ensureConnection(nodeId), noteRef);
            JsonNode result = callAuthenticated(nodeId, "get_feed_detail", Map.of(
                "feed_id", ref.get("feedId"), "xsec_token", ref.get("token"),
                "load_all_comments", includeComments));
            return sanitize(result.deepCopy());
        });
    }

    public JsonNode myProfile(String nodeId) {
        return withConnectionLock(nodeId, () -> profileLocked(nodeId));
    }

    private JsonNode profileLocked(String nodeId) {
        JsonNode profile = callAuthenticated(nodeId, "get_my_profile", Map.of("tab", "note")).deepCopy();
        if (profile instanceof ObjectNode object) {
            ArrayNode notes = JsonNodeFactory.instance.arrayNode();
            JsonNode feeds = profile.path("feeds");
            if (feeds.isArray()) {
                List<JsonNode> readable = referenceFeeds(feeds);
                List<String> refs = storeReferences(nodeId, readable);
                for (int index = 0; index < readable.size(); index++)
                    notes.add(profileNote(readable.get(index), refs.get(index)));
            }
            object.set("notes", notes);
        }
        return sanitize(profile);
    }

    public JsonNode notifications(String nodeId) {
        return sanitize(callAuthenticated(nodeId, "list_notifications", Map.of("tab", "mentions", "limit", 50)).deepCopy());
    }

    public JsonNode callReply(String nodeId, String commentId, String content) {
        return sanitize(callAuthenticated(nodeId, "reply_notification", Map.of("comment_id", commentId, "content", content)).deepCopy());
    }

    public JsonNode callPublish(String nodeId, Map<String, Object> arguments) {
        return sanitize(callAuthenticated(nodeId, "publish_content", arguments).deepCopy());
    }

    public void assertXiaohongshuNode(String nodeId) {
        Node node = nodeRepo.findById(nodeId).orElseThrow(() -> new RuntimeException("外部节点不存在"));
        if (node.getType() != NodeType.INTEGRATION || node.getIntegrationProvider() != IntegrationProvider.XIAOHONGSHU) {
            throw new RuntimeException("目标不是小红书外部节点");
        }
    }

    public void assertAuthenticated(String nodeId) {
        IntegrationConnection connection = ensureConnection(nodeId);
        boolean statusFresh = connection.getLastCheckedAt() != null
            && connection.getLastCheckedAt().isAfter(LocalDateTime.now().minus(AUTH_STATUS_TTL));
        if (statusFresh) {
            if (connection.getAuthStatus() == IntegrationAuthStatus.AUTHENTICATED) return;
            if (connection.getAuthStatus() == IntegrationAuthStatus.ERROR) {
                throw new RuntimeException("无法确认小红书登录状态："
                    + Objects.toString(connection.getLastError(), "服务不可用"));
            }
            throw new AuthenticationRequiredException(connection.getAuthStatus());
        }
        Map<String, Object> status = refreshStatus(nodeId);
        if ("AUTHENTICATED".equals(status.get("authStatus"))) return;
        if ("ERROR".equals(status.get("authStatus"))) {
            throw new RuntimeException("无法确认小红书登录状态：" + Objects.toString(status.get("lastError"), "服务不可用"));
        }
        throw new AuthenticationRequiredException(IntegrationAuthStatus.valueOf(String.valueOf(status.get("authStatus"))));
    }

    public void assertOperator(String nodeId, String accountId) {
        assertXiaohongshuNode(nodeId);
        access.requireCapability(WorkspaceContext.requireWorkspaceId(), accountId, "integration.manage");
    }

    public void assertPublisher(String nodeId, String accountId) {
        assertXiaohongshuNode(nodeId);
        access.requireCapability(WorkspaceContext.requireWorkspaceId(), accountId, "publication.approve");
    }

    public void assertDraftEditor(String nodeId, String accountId) {
        assertXiaohongshuNode(nodeId);
        access.requireCapability(WorkspaceContext.requireWorkspaceId(), accountId, "task.run");
    }

    private Map<String, Object> statusMap(IntegrationConnection c) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("connectionId", c.getId());
        map.put("accountId", Objects.toString(c.getExternalAccountId(), ""));
        map.put("accountGeneration", c.getAccountGeneration());
        map.put("nodeId", c.getNodeId()); map.put("provider", c.getProvider().name());
        map.put("authStatus", c.getAuthStatus().name());
        map.put("accountName", Objects.toString(c.getExternalAccountName(), ""));
        map.put("lastCheckedAt", c.getLastCheckedAt());
        map.put("lastAuthenticatedAt", c.getLastAuthenticatedAt());
        map.put("lastError", Objects.toString(c.getLastError(), ""));
        return map;
    }

    private Map<String, Object> loginQrCodeLocked(String nodeId) {
        IntegrationConnection connection = ensureConnection(nodeId);
        JsonNode result = client.call(connection, "get_login_qrcode", Map.of());
        String dataUrl = findImageDataUrl(result);
        String text = result.path("text").asText("");
        if (dataUrl == null && text.contains("已登录")) return refreshStatus(nodeId);
        if (dataUrl == null) throw new RuntimeException("小红书服务没有返回登录二维码");
        connection.setAuthStatus(IntegrationAuthStatus.QR_PENDING);
        connection.setLastCheckedAt(LocalDateTime.now()); connection.setLastError(null);
        connectionRepo.save(connection);
        Map<String, Object> response = new LinkedHashMap<>(statusMap(connection));
        response.put("qrCodeDataUrl", dataUrl);
        response.put("expiresInSeconds", 240);
        return response;
    }

    private JsonNode callAuthenticated(String nodeId, String toolName, Map<String, Object> arguments) {
        return withConnectionLock(nodeId, () -> {
            IntegrationConnection connection = ensureConnection(nodeId);
            if (connection.getAuthStatus() != IntegrationAuthStatus.AUTHENTICATED) {
                throw new AuthenticationRequiredException(connection.getAuthStatus());
            }
            try {
                return client.call(connection, toolName, arguments);
            } catch (RuntimeException e) {
                if (!isAuthenticationError(e)) throw e;
                markExpired(nodeId, e.getMessage());
                throw new AuthenticationRequiredException(IntegrationAuthStatus.EXPIRED);
            }
        });
    }

    private void markExpired(String nodeId, String reason) {
        withConnectionLock(nodeId, () -> {
            IntegrationConnection connection = ensureConnection(nodeId);
            connection.setAuthStatus(IntegrationAuthStatus.EXPIRED);
            connection.setLastCheckedAt(LocalDateTime.now());
            connection.setLastError(reason);
            connectionRepo.save(connection);
            return null;
        });
    }

    private IntegrationAuthStatus expiredStatus(IntegrationConnection connection) {
        return connection.getLastAuthenticatedAt() == null
            ? IntegrationAuthStatus.NOT_AUTHENTICATED : IntegrationAuthStatus.EXPIRED;
    }

    private boolean isAuthenticationError(Exception error) {
        String message = Objects.toString(error.getMessage(), "").toLowerCase(Locale.ROOT);
        return message.contains("未登录") || message.contains("登录已过期") || message.contains("登录过期")
            || message.contains("请先登录") || message.contains("需要登录") || message.contains("cookie expired") || message.contains("invalid cookie")
            || message.contains("not logged") || message.contains("login required");
    }

    public <T> T withConnectionLock(String nodeId, Supplier<T> action) {
        return withConnectionLock(nodeId, action, true);
    }

    /** Schedulers skip busy connections instead of consuming a worker while a
     * different replica/browser owns the account. Interactive commands still wait. */
    public boolean tryWithConnectionLock(String nodeId, Runnable action) {
        return Boolean.TRUE.equals(withConnectionLock(nodeId, () -> { action.run(); return true; }, false));
    }

    private <T> T withConnectionLock(String nodeId, Supplier<T> action, boolean wait) {
        assertXiaohongshuNode(nodeId);
        ReentrantLock lock = connectionLocks.computeIfAbsent(WorkspaceContext.requireWorkspaceId() + ":" + nodeId, ignored -> new ReentrantLock(true));
        if (wait) lock.lock();
        else if (!lock.tryLock()) return null;
        try {
            if (lock.getHoldCount() > 1) return action.get();
            // PostgreSQL session lock also serializes the same browser across backend replicas.
            try (java.sql.Connection database = dataSource.getConnection()) {
                List<String> held = new ArrayList<>();
                try {
                    if (!acquireAdvisory(database, "xiaohongshu:" + WorkspaceContext.requireWorkspaceId() + ":" + nodeId, held, wait)) return null;
                    // Distinct browser instances may still log in to the same external account.
                    // Once its stable identity is known, serialize that account across organizations/replicas too.
                    String account = connectionRepo.findByNodeId(nodeId).map(IntegrationConnection::getExternalAccountId).orElse(null);
                    if (account != null && !account.isBlank() && !acquireAdvisory(database, "xiaohongshu-account:" + account, held, wait)) return null;
                    return action.get();
                } finally {
                    try (java.sql.PreparedStatement release = database.prepareStatement("select pg_advisory_unlock(hashtextextended(?, 0))")) {
                        Collections.reverse(held);
                        for (String key : held) { release.setString(1, key); release.execute(); }
                    } catch (java.sql.SQLException unlockFailure) {
                        // Returning a session with a leaked advisory lock to the pool is unsafe.
                        try { database.abort(Runnable::run); } catch (Exception ignored) { }
                        throw unlockFailure;
                    }
                }
            } catch (java.sql.SQLException e) { throw new IllegalStateException("小红书连接正在处理中或锁服务不可用，请稍后重试", e); }
        } finally { lock.unlock(); }
    }

    private boolean acquireAdvisory(java.sql.Connection database, String key, List<String> held, boolean wait) throws java.sql.SQLException {
        // A cancellation/acknowledgement failure can arrive after PostgreSQL granted the session lock.
        // Register the attempted key first; unlocking an ungranted key is harmless, omitting a granted key leaks it into the pool.
        held.add(key);
        String function = wait ? "pg_advisory_lock" : "pg_try_advisory_lock";
        try (java.sql.PreparedStatement statement = database.prepareStatement("select " + function + "(hashtextextended(?, 0))")) {
            statement.setQueryTimeout(wait ? 120 : 5); statement.setString(1, key);
            if (wait) { statement.execute(); return true; }
            try (java.sql.ResultSet result = statement.executeQuery()) {
                boolean acquired = result.next() && result.getBoolean(1);
                if (!acquired) held.remove(key); // Confirmed non-grant; no unlock or warning needed.
                return acquired;
            }
        } catch (java.sql.SQLException failure) {
            String state = failure.getSQLState();
            if (state == null || state.startsWith("08")) {
                // The server/session state cannot be established after a connection-level failure.
                try { database.abort(Runnable::run); } catch (Exception abortFailure) { failure.addSuppressed(abortFailure); }
            }
            throw failure;
        }
    }

    public Map<String, Object> capabilities(String nodeId) {
        IntegrationConnection current = ensureConnection(nodeId);
        Optional<JsonNode> cached = client.cachedCapabilities(current);
        if (cached.isPresent()) return capabilityMap(current, cached.orElseThrow());
        return withConnectionLock(nodeId, () -> {
            IntegrationConnection connection = ensureConnection(nodeId);
            return capabilityMap(connection, client.capabilities(connection));
        });
    }

    private Map<String, Object> capabilityMap(IntegrationConnection connection, JsonNode tools) {
        boolean detailComments = false;
        for (JsonNode tool : tools) if ("get_feed_detail".equals(tool.path("name").asText()))
            detailComments = tool.path("inputSchema").path("properties").has("load_all_comments");
        return Map.of("connectionId", connection.getId(), "tools", tools,
            "noteCommentsSupported", detailComments, "completeCommentInboxSupported", false,
            "notificationSource", "mentions", "schedulingMode", "LOCAL_REVIEWED_QUEUE", "searchPaginationSupported", false);
    }

    public JsonNode comments(String nodeId, String noteRef) {
        if (!Boolean.TRUE.equals(capabilities(nodeId).get("noteCommentsSupported")))
            throw new IllegalStateException("当前实例未声明笔记评论读取能力");
        JsonNode result = getNote(nodeId, noteRef, true);
        JsonNode detail = result.has("data") ? result.path("data") : result;
        JsonNode comments = detail.path("comments");
        if (!comments.isArray() && !comments.path("list").isArray())
            throw new IllegalStateException("评论返回格式无法识别，请刷新重试；这不是没有评论");
        ObjectNode response = JsonNodeFactory.instance.objectNode();
        response.set("comments", comments);
        response.put("commentsPartial", detail.path("commentsPartial").asBoolean(false) || comments.path("hasMore").asBoolean(false));
        return response;
    }

    public IntegrationConnection requirePublishIdentity(String nodeId) {
        assertAuthenticated(nodeId);
        IntegrationConnection connection = ensureConnection(nodeId);
        if (connection.getExternalAccountId() == null || connection.getExternalAccountId().isBlank())
            throw new IllegalStateException("当前实例无法提供稳定账号 ID，不能确认发布目标，请刷新登录状态或升级连接器");
        return connection;
    }

    public void verifyTarget(String nodeId, String connectionId, long generation, String accountId) {
        IntegrationConnection current = requirePublishIdentity(nodeId);
        assertTargetMatches(current, connectionId, generation, accountId);
        // A write requires a fresh account identity, even while the normal read-status TTL is valid.
        Map<String, Object> verification = refreshStatus(nodeId);
        if (verification.get("lastError") != null && !verification.get("lastError").toString().isBlank())
            throw new IllegalStateException("暂时无法确认小红书目标账号，请连接恢复后重新审核发布");
        assertTargetMatches(requirePublishIdentity(nodeId), connectionId, generation, accountId);
    }

    private void assertTargetMatches(IntegrationConnection current, String connectionId, long generation, String accountId) {
        if (!Objects.equals(connectionId, current.getId()) || generation != current.getAccountGeneration()
                || !Objects.equals(accountId, current.getExternalAccountId()))
            throw new IllegalStateException("小红书账号已变更，请重新确认目标账号并提交审核");
    }

    public static final class AuthenticationRequiredException extends RuntimeException {
        private final IntegrationAuthStatus authStatus;
        public AuthenticationRequiredException(IntegrationAuthStatus authStatus) {
            super("小红书登录已失效，请重新扫码登录");
            this.authStatus = authStatus == IntegrationAuthStatus.NOT_AUTHENTICATED
                ? IntegrationAuthStatus.NOT_AUTHENTICATED : IntegrationAuthStatus.EXPIRED;
        }
        public IntegrationAuthStatus getAuthStatus() { return authStatus; }
    }

    private String lineValue(String text, String prefix) {
        for (String line : text.split("\\R")) if (line.trim().startsWith(prefix)) return line.trim().substring(prefix.length()).trim();
        return "";
    }

    private String findImageDataUrl(JsonNode node) {
        if (node == null) return null;
        if (node.isObject() && "image".equals(node.path("type").asText()) && node.has("data")) {
            return "data:" + node.path("mimeType").asText("image/png") + ";base64," + node.path("data").asText();
        }
        if (node.isContainerNode()) for (JsonNode child : node) { String found = findImageDataUrl(child); if (found != null) return found; }
        return null;
    }

    private String firstText(JsonNode node, String... keys) {
        for (String key : keys) { String value = node.path(key).asText(""); if (!value.isBlank()) return value; }
        return "";
    }

    private List<JsonNode> referenceFeeds(JsonNode feeds) {
        List<JsonNode> readable = new ArrayList<>();
        for (JsonNode feed : feeds) {
            if (!firstText(feed, "id", "feedId", "noteId").isBlank()
                    && !firstText(feed, "xsecToken", "xsec_token").isBlank()) readable.add(feed);
        }
        return readable;
    }

    private List<String> storeReferences(String nodeId, List<JsonNode> feeds) {
        if (feeds.isEmpty()) return List.of();
        return references.storeAll(ensureConnection(nodeId), feeds.stream().map(feed ->
            new XiaohongshuReferenceService.FeedReference(firstText(feed, "id", "feedId", "noteId"),
                firstText(feed, "xsecToken", "xsec_token"))).toList());
    }

    private ObjectNode profileNote(JsonNode feed, String noteRef) {

        JsonNode card = feed.has("noteCard") ? feed.path("noteCard") : feed.path("note_card");
        JsonNode interaction = card.has("interactInfo") ? card.path("interactInfo") : card.path("interact_info");
        JsonNode cover = card.path("cover");
        ObjectNode note = JsonNodeFactory.instance.objectNode();
        note.put("noteRef", noteRef);
        note.put("title", firstText(card, "displayTitle", "display_title", "title"));
        note.put("author", firstText(card.path("user"), "nickname", "nickName", "nick_name"));
        note.put("type", firstText(feed, "modelType", "model_type"));
        note.put("likedCount", firstText(interaction, "likedCount", "likeCount", "liked_count"));
        note.put("commentCount", firstText(interaction, "commentCount", "comment_count"));
        note.put("coverUrl", firstText(cover, "urlPre", "url_pre", "urlDefault", "url_default", "url"));
        return note;
    }

    private JsonNode sanitize(JsonNode node) {
        if (node instanceof ObjectNode object) {
            List<String> remove = new ArrayList<>();
            object.fieldNames().forEachRemaining(name -> {
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.contains("token") || lower.contains("cookie")) remove.add(name);
            });
            remove.forEach(object::remove); object.fields().forEachRemaining(entry -> sanitize(entry.getValue()));
        } else if (node instanceof ArrayNode array) array.forEach(this::sanitize);
        return node;
    }
}
