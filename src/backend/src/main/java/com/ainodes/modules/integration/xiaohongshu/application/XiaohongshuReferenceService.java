package com.ainodes.modules.integration.xiaohongshu.application;

import com.ainodes.modules.integration.domain.IntegrationConnection;
import com.ainodes.platform.tenancy.WorkspaceContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@Service
public class XiaohongshuReferenceService {
    public record FeedReference(String feedId, String token) {}
    private static final int BATCH_SIZE = 100;
    // One round trip per page; the hash tag keeps all keys in the same cluster slot.
    private static final DefaultRedisScript<Long> STORE = new DefaultRedisScript<>(
        "for i,key in ipairs(KEYS) do redis.call('SET',key,ARGV[i],'EX',86400) end return #KEYS", Long.class);
    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    public XiaohongshuReferenceService(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis; this.objectMapper = objectMapper;
    }

    public List<String> storeAll(IntegrationConnection connection, List<FeedReference> feeds) {
        String scope = scope(connection);
        List<String> refs = new ArrayList<>(), keys = new ArrayList<>(), values = new ArrayList<>();
        try {
            // Validate/serialize the entire result before writing any chunk.
            for (FeedReference feed : feeds) {
                if (feed == null || feed.feedId() == null || feed.feedId().isBlank()
                        || feed.token() == null || feed.token().isBlank())
                    throw new IllegalArgumentException("笔记引用缺少必要信息");
                String ref = reference(scope, feed.feedId());
                refs.add(ref); keys.add(key(scope, ref));
                values.add(objectMapper.writeValueAsString(Map.of(
                    "scope", scope, "feedId", feed.feedId(), "token", feed.token())));
            }
            for (int start = 0; start < keys.size(); start += BATCH_SIZE) {
                int end = Math.min(start + BATCH_SIZE, keys.size());
                Long stored = redis.execute(STORE, keys.subList(start, end), values.subList(start, end).toArray());
                if (stored == null || stored != end - start) throw new IllegalStateException("笔记引用未完整保存");
            }
            return refs;
        } catch (IllegalArgumentException e) { throw e; }
        catch (Exception e) { throw new RuntimeException("无法保存小红书临时引用", e); }
    }

    public Map<String, String> resolve(IntegrationConnection connection, String ref) {
        String scope = scope(connection);
        if (ref == null || !ref.matches("v2_[A-Za-z0-9_-]{43}")) throw expired();
        try {
            String value = redis.opsForValue().get(key(scope, ref));
            if (value == null) throw expired();
            var result = objectMapper.readTree(value);
            String feedId = result.path("feedId").asText(""), token = result.path("token").asText("");
            if (!scope.equals(result.path("scope").asText()) || feedId.isBlank() || token.isBlank()
                    || !ref.equals(reference(scope, feedId))) throw expired();
            return Map.of("feedId", feedId, "token", token);
        } catch (RuntimeException e) { throw e; }
        catch (Exception e) { throw new RuntimeException("无法读取小红书临时引用", e); }
    }

    private static IllegalArgumentException expired() {
        return new IllegalArgumentException("笔记引用已过期或账号已变更，请重新搜索或刷新账号笔记列表");
    }
    private static String scope(IntegrationConnection connection) {
        WorkspaceContext.requireSame(connection.getWorkspaceId());
        if (connection.getId() == null || connection.getId().isBlank() || connection.getNodeId() == null
                || connection.getNodeId().isBlank() || connection.getAccountGeneration() < 1)
            throw new IllegalArgumentException("小红书连接缺少有效身份版本");
        return digest(connection.getWorkspaceId() + ":" + connection.getNodeId() + ":"
            + connection.getId() + ":" + connection.getAccountGeneration());
    }
    private static String reference(String scope, String feedId) { return "v2_" + digest(scope + ":" + feedId); }
    private static String key(String scope, String ref) { return "cowoker:xhs:note-ref:v2:{" + scope + "}:" + ref; }
    private static String digest(String text) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException("无法生成小红书笔记引用", e); }
    }
}
