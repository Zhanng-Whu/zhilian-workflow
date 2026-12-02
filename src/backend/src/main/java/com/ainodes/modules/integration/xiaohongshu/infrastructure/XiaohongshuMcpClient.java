package com.ainodes.modules.integration.xiaohongshu.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.ainodes.modules.integration.domain.IntegrationConnection;
import com.ainodes.platform.tenancy.WorkspaceContext;
import java.util.concurrent.ConcurrentHashMap;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestTemplate;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class XiaohongshuMcpClient {
    private final ObjectMapper objectMapper;
    private final RestTemplate restTemplate;
    private final AtomicLong ids = new AtomicLong(1);
    private static final Set<String> RETRYABLE_READ_TOOLS = Set.of(
        "check_login_status", "get_login_qrcode", "search_feeds",
        "get_feed_detail", "get_my_profile", "list_notifications");
    private final XiaohongshuEndpointRegistry endpoints;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private static final class Session {
        final String endpoint;
        String id;
        volatile JsonNode tools;
        boolean initialized;
        Session(String endpoint) { this.endpoint = endpoint; }
    }

    public XiaohongshuMcpClient(ObjectMapper objectMapper, XiaohongshuEndpointRegistry endpoints,
                                @Value("${xiaohongshu.timeout-ms:90000}") int timeoutMs) {
        this.objectMapper = objectMapper;
        this.endpoints = endpoints;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Math.min(timeoutMs, 10_000));
        factory.setReadTimeout(timeoutMs);
        this.restTemplate = new RestTemplate(factory);
    }

    public JsonNode call(IntegrationConnection connection, String toolName, Map<String, Object> arguments) {
        Session session = session(connection);
        synchronized (session) {
            if ("check_login_status".equals(toolName)) {
                String identityUrl = endpoints.loginStatusUrl(connection);
                if (identityUrl != null) return readOfficialLoginStatus(identityUrl);
            }
            return call(session, toolName, arguments, true);
        }
    }

    /** The operator explicitly opts into the inspected official REST contract. Same origin as this MCP instance. */
    private JsonNode readOfficialLoginStatus(String url) {
        try {
            ResponseEntity<String> response = restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(baseHeaders()), String.class);
            JsonNode envelope = objectMapper.readTree(response.getBody());
            JsonNode status = envelope.path("data");
            if (!envelope.path("success").asBoolean(false) || !status.path("is_logged_in").isBoolean())
                throw new IllegalStateException("登录身份接口未返回已验证格式");
            return status;
        } catch (Exception e) { throw new XiaohongshuMcpException("无法从独立实例确认登录身份，请检查连接或稍后重试", false, e); }
    }

    public JsonNode capabilities(IntegrationConnection connection) {
        Session session = session(connection);
        JsonNode cached = session.tools;
        if (cached != null) return cached.deepCopy();
        synchronized (session) {
            try {
                initializedHeaders(session);
                return session.tools.deepCopy();
            } catch (Exception e) { throw new XiaohongshuMcpException("无法读取小红书工具能力：" + e.getMessage(), false, e); }
        }
    }

    /** tools/list is immutable session metadata, not a browser/account operation.
     * A volatile snapshot is published only after a validated initialization. */
    public java.util.Optional<JsonNode> cachedCapabilities(IntegrationConnection connection) {
        JsonNode cached = session(connection).tools;
        return cached == null ? java.util.Optional.empty() : java.util.Optional.of(cached.deepCopy());
    }

    public void resetSession(IntegrationConnection connection) { sessions.remove(connection.getId()); }

    private Session session(IntegrationConnection connection) {
        String workspaceId = WorkspaceContext.requireWorkspaceId();
        if (!workspaceId.equals(connection.getWorkspaceId())) throw new SecurityException("连接不属于当前空间");
        return sessions.computeIfAbsent(connection.getId(), ignored -> new Session(endpoints.endpoint(connection)));
    }

    private JsonNode call(Session session, String toolName, Map<String, Object> arguments, boolean allowSessionRetry) {
        try {
            HttpHeaders headers = initializedHeaders(session);
            boolean supported = false;
            for (JsonNode tool : session.tools) if (toolName.equals(tool.path("name").asText())) supported = true;
            if (!supported) throw new XiaohongshuMcpException("当前小红书实例不支持工具：" + toolName, false);
            JsonNode envelope = post(session, headers, Map.of(
                "jsonrpc", "2.0", "id", ids.getAndIncrement(), "method", "tools/call",
                "params", Map.of("name", toolName, "arguments", arguments == null ? Map.of() : arguments)));

            if (envelope.has("error")) {
                String message = envelope.path("error").path("message").asText("小红书服务调用失败");
                if (isSessionFailure(message)) throw new McpSessionInvalidException(message);
                throw new XiaohongshuMcpException(message, false);
            }
            JsonNode result = envelope.path("result");
            if (result.path("isError").asBoolean(false)) {
                String message = contentText(result);
                if (isSessionFailure(message)) throw new McpSessionInvalidException(message);
                throw new XiaohongshuMcpException(message, false);
            }
            JsonNode content = result.path("content");
            if (content.isArray()) {
                for (JsonNode item : content) {
                    if ("image".equals(item.path("type").asText())) return result;
                }
            }
            String text = contentText(result);
            if (!text.isBlank()) {
                try { return objectMapper.readTree(text); }
                catch (Exception ignored) { return objectMapper.createObjectNode().put("text", text); }
            }
            return result;
        } catch (McpSessionInvalidException e) {
            clearSession(session);
            if (allowSessionRetry && RETRYABLE_READ_TOOLS.contains(toolName)) {
                return call(session, toolName, arguments, false);
            }
            throw new XiaohongshuMcpException("小红书服务会话已失效，请核对操作状态", !RETRYABLE_READ_TOOLS.contains(toolName), e);
        } catch (XiaohongshuMcpException e) {
            throw e;
        } catch (HttpStatusCodeException e) {
            boolean invalidSession = session.id != null
                && (e.getStatusCode().value() == 404 || e.getStatusCode().value() == 410
                    || isSessionFailure(e.getResponseBodyAsString()));
            if (invalidSession) {
                clearSession(session);
                if (allowSessionRetry && RETRYABLE_READ_TOOLS.contains(toolName)) {
                    return call(session, toolName, arguments, false);
                }
            }
            throw new XiaohongshuMcpException("小红书服务不可用：HTTP " + e.getStatusCode().value(), !RETRYABLE_READ_TOOLS.contains(toolName), e);
        } catch (ResourceAccessException e) {
            throw new XiaohongshuMcpException("小红书服务超时，操作结果暂时无法确认", true, e);
        } catch (Exception e) {
            throw new XiaohongshuMcpException("小红书服务不可用：" + e.getMessage(), !RETRYABLE_READ_TOOLS.contains(toolName), e);
        }
    }

    private HttpHeaders initializedHeaders(Session session) throws Exception {
        HttpHeaders headers = baseHeaders();
        if (session.initialized) {
            if (session.id != null && !session.id.isBlank()) headers.set("Mcp-Session-Id", session.id);
            return headers;
        }
        JsonNode initialize = post(session, headers, Map.of(
            "jsonrpc", "2.0", "id", ids.getAndIncrement(), "method", "initialize",
            "params", Map.of("protocolVersion", "2025-03-26", "capabilities", Map.of(),
                "clientInfo", Map.of("name", "cowoker", "version", "1.0"))));
        String initializedSessionId = initialize.path("_sessionId").asText("");
        if (!initializedSessionId.isBlank()) {
            session.id = initializedSessionId;
            headers.set("Mcp-Session-Id", initializedSessionId);
        }
        post(session, headers, Map.of("jsonrpc", "2.0", "method", "notifications/initialized", "params", Map.of()));
        JsonNode listed = post(session, headers, Map.of("jsonrpc", "2.0", "id", ids.getAndIncrement(), "method", "tools/list", "params", Map.of()));
        if (listed.has("error") || !listed.path("result").path("tools").isArray()) {
            clearSession(session);
            throw new XiaohongshuMcpException("小红书实例未返回有效 tools/list，无法验证能力", false);
        }
        session.tools = listed.path("result").path("tools");
        session.initialized = true;
        return headers;
    }

    private void clearSession(Session session) {
        session.id = null;
        session.tools = null; session.initialized = false;
    }

    private boolean isSessionFailure(String value) {
        String message = value == null ? "" : value.toLowerCase(Locale.ROOT);
        return message.contains("session") && (message.contains("invalid")
            || message.contains("expired") || message.contains("not found")
            || message.contains("missing") || message.contains("unknown"));
    }

    private JsonNode post(Session session, HttpHeaders headers, Map<String, Object> body) throws Exception {
        ResponseEntity<String> response = restTemplate.exchange(session.endpoint, HttpMethod.POST,
            new HttpEntity<>(body, headers), String.class);
        String responseSessionId = response.getHeaders().getFirst("Mcp-Session-Id");
        JsonNode node = response.getBody() == null || response.getBody().isBlank()
            ? objectMapper.createObjectNode() : parseEnvelope(response.getBody());
        if (responseSessionId != null && !responseSessionId.isBlank()) {
            session.id = responseSessionId;
        }
        if (responseSessionId != null && !responseSessionId.isBlank() && node.isObject()) {
            ((com.fasterxml.jackson.databind.node.ObjectNode) node).put("_sessionId", responseSessionId);
        }
        return node;
    }

    private JsonNode parseEnvelope(String body) throws Exception {
        String trimmed = body.trim();
        if (trimmed.startsWith("data:")) {
            String last = "";
            for (String line : trimmed.split("\\R")) if (line.startsWith("data:")) last = line.substring(5).trim();
            trimmed = last;
        }
        return objectMapper.readTree(trimmed);
    }

    private String contentText(JsonNode result) {
        JsonNode content = result.path("content");
        if (!content.isArray()) return "";
        StringBuilder text = new StringBuilder();
        for (JsonNode item : content) {
            if ("text".equals(item.path("type").asText()) && item.has("text")) {
                if (!text.isEmpty()) text.append('\n');
                text.append(item.path("text").asText());
            }
        }
        return text.toString().trim();
    }

    private HttpHeaders baseHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setAccept(java.util.List.of(MediaType.APPLICATION_JSON, MediaType.valueOf("text/event-stream")));
        return headers;
    }

    private static final class McpSessionInvalidException extends RuntimeException {
        private McpSessionInvalidException(String message) { super(message); }
    }

    public static final class XiaohongshuMcpException extends RuntimeException {
        private final boolean ambiguous;
        public XiaohongshuMcpException(String message, boolean ambiguous) { super(message); this.ambiguous = ambiguous; }
        public XiaohongshuMcpException(String message, boolean ambiguous, Throwable cause) { super(message, cause); this.ambiguous = ambiguous; }
        public boolean isAmbiguous() { return ambiguous; }
    }
}
