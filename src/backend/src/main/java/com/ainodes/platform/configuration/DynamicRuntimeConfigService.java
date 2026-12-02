package com.ainodes.platform.configuration;

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.config.ConfigService;
import com.alibaba.nacos.api.config.listener.Listener;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

@Service
public class DynamicRuntimeConfigService {

    private static final Logger log = LoggerFactory.getLogger(DynamicRuntimeConfigService.class);

    public record Snapshot(
        String version,
        String apiBaseUrl,
        String model,
        String reasoningEffort,
        int maxTokens,
        int apiTimeoutMs,
        int executionConcurrency,
        int maxToolIterations,
        int contextCharLimit,
        int maxRounds,
        int nodeTimeoutSeconds,
        int maxSnapshotsPerNode,
        int maxRunsPerNode,
        boolean providerEnabled
    ) {}

    @Value("${nacos.enabled:true}") private boolean enabled;
    @Value("${nacos.server-addr:localhost:8848}") private String serverAddr;
    @Value("${nacos.namespace:}") private String namespace;
    @Value("${nacos.group:COWOKER}") private String group;
    @Value("${nacos.data-id:cowoker-runtime.json}") private String dataId;
    @Value("${ai.provider.base-url:}") private String defaultApiBaseUrl;
    @Value("${ai.provider.model:}") private String defaultModel;
    @Value("${ai.provider.reasoning-effort:${deepseek.api.reasoning-effort:high}}") private String defaultReasoningEffort;
    @Value("${ai.provider.max-tokens:${deepseek.api.max-tokens:60000}}") private int defaultMaxTokens;
    @Value("${ai.provider.timeout-ms:${deepseek.api.timeout-ms:300000}}") private int defaultApiTimeoutMs;
    @Value("${execution.concurrency:10}") private int defaultExecutionConcurrency;
    @Value("${execution.max-tool-iterations:80}") private int defaultMaxToolIterations;
    @Value("${execution.context-char-limit:900000}") private int defaultContextCharLimit;
    @Value("${execution.max-rounds:160}") private int defaultMaxRounds;
    @Value("${execution.node-timeout-seconds:1800}") private int defaultNodeTimeoutSeconds;
    @Value("${storage.max-context-snapshots-per-node:50}") private int defaultMaxSnapshots;
    @Value("${storage.max-execution-runs-per-node:200}") private int defaultMaxRuns;

    private final ObjectMapper objectMapper;
    private final AtomicReference<Snapshot> current = new AtomicReference<>();
    private final ThreadLocal<Snapshot> pinned = new ThreadLocal<>();
    private volatile ConfigService nacos;

    public DynamicRuntimeConfigService(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    public void initialize() {
        current.set(defaultSnapshot());
        connectIfNeeded();
    }

    @Scheduled(fixedDelay = 30000, initialDelay = 30000)
    public void reconnect() {
        connectIfNeeded();
    }

    @PreDestroy
    public void shutdown() {
        try {
            if (nacos != null) nacos.shutDown();
        } catch (Exception ignored) {
        }
    }

    public Snapshot current() {
        Snapshot snapshot = pinned.get();
        return snapshot != null ? snapshot : current.get();
    }

    public Snapshot pinCurrent() {
        Snapshot snapshot = current.get();
        pinned.set(snapshot);
        return snapshot;
    }

    public void pin(Snapshot snapshot) {
        pinned.set(snapshot);
    }

    public void clearPinned() {
        pinned.remove();
    }

    private synchronized void connectIfNeeded() {
        if (!enabled || nacos != null) return;
        try {
            Properties properties = new Properties();
            properties.setProperty("serverAddr", serverAddr);
            if (namespace != null && !namespace.isBlank()) {
                properties.setProperty("namespace", namespace);
            }
            ConfigService service = NacosFactory.createConfigService(properties);
            String content = service.getConfig(dataId, group, 3000);
            if (content == null || content.isBlank()) {
                content = defaultContent();
                service.publishConfig(dataId, group, content, "json");
            }
            apply(content);
            service.addListener(dataId, group, new Listener() {
                @Override public Executor getExecutor() { return null; }
                @Override public void receiveConfigInfo(String configInfo) { apply(configInfo); }
            });
            nacos = service;
            log.info("Nacos 动态配置已连接: {}/{}/{}", serverAddr, group, dataId);
        } catch (Exception e) {
            log.warn("Nacos 暂不可用，继续使用本地配置: {}", e.getMessage());
        }
    }

    private void apply(String content) {
        if (content == null || content.isBlank()) return;
        try {
            Map<String, Object> values = objectMapper.readValue(content, new TypeReference<>() {});
            Snapshot defaults = defaultSnapshot();
            Snapshot updated = new Snapshot(
                hash(content),
                text(values, "ai.provider.base-url", text(values, "deepseek.api.base-url", defaults.apiBaseUrl())),
                text(values, "ai.provider.model", text(values, "deepseek.api.model", defaults.model())),
                text(values, "ai.provider.reasoning-effort", text(values, "deepseek.api.reasoning-effort", defaults.reasoningEffort())),
                number(values, "ai.provider.max-tokens", number(values, "deepseek.api.max-tokens", defaults.maxTokens())),
                number(values, "ai.provider.timeout-ms", number(values, "deepseek.api.timeout-ms", defaults.apiTimeoutMs())),
                number(values, "execution.concurrency", defaults.executionConcurrency()),
                number(values, "execution.max-tool-iterations", defaults.maxToolIterations()),
                number(values, "execution.context-char-limit", defaults.contextCharLimit()),
                number(values, "execution.max-rounds", defaults.maxRounds()),
                number(values, "execution.node-timeout-seconds", defaults.nodeTimeoutSeconds()),
                number(values, "storage.max-context-snapshots-per-node", defaults.maxSnapshotsPerNode()),
                number(values, "storage.max-execution-runs-per-node", defaults.maxRunsPerNode()),
                bool(values, "ai.provider.enabled", bool(values, "deepseek.provider-enabled", true))
            );
            current.set(updated);
            log.info("动态配置已更新，版本={}", updated.version());
        } catch (Exception e) {
            log.error("忽略无效的 Nacos 配置，继续使用版本 {}: {}", current.get().version(), e.getMessage());
        }
    }

    private Snapshot defaultSnapshot() {
        String seed = String.join("|", defaultApiBaseUrl, defaultModel, defaultReasoningEffort,
            String.valueOf(defaultMaxTokens), String.valueOf(defaultApiTimeoutMs), String.valueOf(defaultExecutionConcurrency),
            String.valueOf(defaultMaxToolIterations), String.valueOf(defaultContextCharLimit),
            String.valueOf(defaultMaxRounds), String.valueOf(defaultNodeTimeoutSeconds),
            String.valueOf(defaultMaxSnapshots), String.valueOf(defaultMaxRuns));
        return new Snapshot(hash(seed), defaultApiBaseUrl, defaultModel, defaultReasoningEffort, defaultMaxTokens,
            defaultApiTimeoutMs, defaultExecutionConcurrency, defaultMaxToolIterations, defaultContextCharLimit,
            defaultMaxRounds, defaultNodeTimeoutSeconds, defaultMaxSnapshots, defaultMaxRuns, true);
    }

    private String defaultContent() throws Exception {
        Snapshot value = defaultSnapshot();
        return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(Map.ofEntries(
            Map.entry("ai.provider.enabled", value.providerEnabled()),
            Map.entry("ai.provider.base-url", value.apiBaseUrl()),
            Map.entry("ai.provider.model", value.model()),
            Map.entry("ai.provider.reasoning-effort", value.reasoningEffort()),
            Map.entry("ai.provider.max-tokens", value.maxTokens()),
            Map.entry("ai.provider.timeout-ms", value.apiTimeoutMs()),
            Map.entry("execution.concurrency", value.executionConcurrency()),
            Map.entry("execution.max-tool-iterations", value.maxToolIterations()),
            Map.entry("execution.context-char-limit", value.contextCharLimit()),
            Map.entry("execution.max-rounds", value.maxRounds()),
            Map.entry("execution.node-timeout-seconds", value.nodeTimeoutSeconds()),
            Map.entry("storage.max-context-snapshots-per-node", value.maxSnapshotsPerNode()),
            Map.entry("storage.max-execution-runs-per-node", value.maxRunsPerNode())
        ));
    }

    private String hash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private String text(Map<String, Object> values, String key, String fallback) {
        Object value = values.get(key);
        return value == null || String.valueOf(value).isBlank() ? fallback : String.valueOf(value);
    }

    private int number(Map<String, Object> values, String key, int fallback) {
        Object value = values.get(key);
        if (value instanceof Number number) return number.intValue();
        try { return value == null ? fallback : Integer.parseInt(String.valueOf(value)); }
        catch (NumberFormatException e) { return fallback; }
    }

    private boolean bool(Map<String, Object> values, String key, boolean fallback) {
        Object value = values.get(key);
        return value == null ? fallback : Boolean.parseBoolean(String.valueOf(value));
    }
}
