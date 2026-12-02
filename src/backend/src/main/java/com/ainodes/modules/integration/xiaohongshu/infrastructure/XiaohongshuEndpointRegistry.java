package com.ainodes.modules.integration.xiaohongshu.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.nio.file.Path;
import java.util.*;

/** Operator-owned assignments. User requests cannot supply an endpoint or a cookie directory. */
@Component
public class XiaohongshuEndpointRegistry {
    private final Map<String, String> endpoints = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, String> loginStatusUrls = new java.util.concurrent.ConcurrentHashMap<>();
    private Path encryptedPath, keyPath;
    private ObjectMapper mapper;
    private long lastChecked;
    @org.springframework.beans.factory.annotation.Autowired
    public XiaohongshuEndpointRegistry(ObjectMapper mapper,
            @Value("${xiaohongshu.connections-json:${XIAOHONGSHU_CONNECTIONS_JSON:{}}}") String configuration,
            @Value("${xiaohongshu.connections-file:${XIAOHONGSHU_CONNECTIONS_FILE:}}") String encryptedFile,
            @Value("${xiaohongshu.secret-key-file:${XIAOHONGSHU_SECRET_KEY_FILE:}}") String keyFile) {
        this(mapper, encryptedFile.isBlank() ? configuration : com.ainodes.platform.security.LocalSecretFile.read(
            Path.of(encryptedFile), Path.of(keyFile), "cowoker:xhs:connections:v1", mapper));
        if (!encryptedFile.isBlank()) { this.encryptedPath = Path.of(encryptedFile); this.keyPath = Path.of(keyFile); this.mapper = mapper; }
        if (!encryptedFile.isBlank() && !configuration.isBlank() && !"{}".equals(configuration.trim()))
            throw new IllegalArgumentException("小红书加密文件与明文配置不能同时启用");
    }
    public XiaohongshuEndpointRegistry(ObjectMapper mapper, String configuration) {
        try {
            JsonNode root = mapper.readTree(configuration);
            if (!root.isObject()) throw new IllegalArgumentException("配置必须是 JSON 对象");
            Set<String> urls = new HashSet<>(), instances = new HashSet<>(), profiles = new HashSet<>();
            root.fields().forEachRemaining(entry -> {
                JsonNode value = entry.getValue();
                URI uri = URI.create(value.path("url").asText()).normalize();
                String instance = value.path("instanceId").asText("").trim();
                String profile = value.path("profileDirectory").asText("").trim();
                if (!Set.of("http", "https").contains(uri.getScheme()) || uri.getHost() == null
                        || uri.getUserInfo() != null || uri.getFragment() != null || uri.getQuery() != null
                        || instance.isBlank() || profile.isBlank() || !Path.of(profile).isAbsolute()) {
                    throw new IllegalArgumentException("每个节点须配置有效 URL、独立 instanceId 和绝对 profileDirectory");
                }
                String endpoint = uri.toString().replaceAll("/+$", "");
                String normalizedProfile = Path.of(profile).normalize().toString();
                if (!urls.add(endpoint) || !instances.add(instance) || !profiles.add(normalizedProfile)) {
                    throw new IllegalArgumentException("小红书连接不得共用 endpoint、实例或浏览器目录");
                }
                String statusPath = value.path("loginStatusPath").asText("");
                if (!statusPath.isBlank()) {
                    if (!"/api/v1/login/status".equals(statusPath)) throw new IllegalArgumentException("未知的登录身份接口契约");
                    loginStatusUrls.put(entry.getKey(), uri.resolve(statusPath).toString());
                }
                endpoints.put(entry.getKey(), endpoint);
            });
        } catch (Exception e) { throw new IllegalArgumentException("小红书独立连接配置无效，请检查独立实例与目录映射"); }
    }
    // Only connections present before V31 may resolve the old workspace assignment.
    // New nodes cannot silently borrow another node's logged-in browser.
    private String assignmentKey(com.ainodes.modules.integration.domain.IntegrationConnection connection) {
        if (connection.isLegacyWorkspaceEndpoint()) return connection.getWorkspaceId();
        String key = connection.getWorkspaceId() + "/" + connection.getNodeId();
        if (!endpoints.containsKey(key)) refreshAssignments();
        if (endpoints.containsKey(key)) return key;
        throw new IllegalStateException("当前节点尚未分配独立小红书实例，请管理员配置连接后再登录");
    }
    public String endpoint(com.ainodes.modules.integration.domain.IntegrationConnection connection) { return endpoint(assignmentKey(connection)); }
    public String loginStatusUrl(com.ainodes.modules.integration.domain.IntegrationConnection connection) {
        String key = assignmentKey(connection); endpoint(key); return loginStatusUrls.get(key);
    }
    public String endpoint(String key) {
        if (!endpoints.containsKey(key)) refreshAssignments();
        String endpoint = endpoints.get(key);
        if (endpoint == null) throw new IllegalStateException("当前节点尚未分配独立小红书实例，请管理员配置连接后再登录");
        return endpoint;
    }
    private synchronized void refreshAssignments() {
        if (encryptedPath == null || System.currentTimeMillis() - lastChecked < 1000) return;
        lastChecked = System.currentTimeMillis();
        var next = new XiaohongshuEndpointRegistry(mapper, com.ainodes.platform.security.LocalSecretFile.read(encryptedPath, keyPath, "cowoker:xhs:connections:v1", mapper));
        for (var entry : endpoints.entrySet()) if (!Objects.equals(entry.getValue(), next.endpoints.get(entry.getKey())) || !Objects.equals(loginStatusUrls.get(entry.getKey()), next.loginStatusUrls.get(entry.getKey())))
            throw new IllegalStateException("运行中只可追加独立连接；迁移现有连接须先停止任务并执行受控重置");
        loginStatusUrls.putAll(next.loginStatusUrls);
        endpoints.putAll(next.endpoints);
    }
}
