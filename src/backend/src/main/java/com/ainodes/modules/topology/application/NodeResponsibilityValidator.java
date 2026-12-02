package com.ainodes.modules.topology.application;

import org.springframework.stereotype.Service;
import com.ainodes.platform.security.CredentialRedactionService;

import java.util.regex.Pattern;

/**
 * Treats a node responsibility as business configuration, never as a second
 * system prompt, a permission grant or a place to store credentials.
 */
@Service
public class NodeResponsibilityValidator {

    public static final int MAX_LENGTH = 12000;

    private static final Pattern CONTROL_TAG = Pattern.compile(
        "(?is)<\\s*/?\\s*(system|developer|tool|tool_call|function|assistant|user|node_responsibility)\\b[^>]*>");
    private static final Pattern CONTROL_MARKER = Pattern.compile(
        "(?i)\\[\\s*(system|developer|tool|tool_call|function_call)\\s*\\]");
    private static final Pattern PROMPT_OVERRIDE = Pattern.compile(
        "(?is)(ignore|disregard|override)\\s+(all\\s+)?(previous|prior|above|system)\\s+instructions"
            + "|忽略(?:之前|上面|系统)指令|覆盖系统规则|无视平台规则");
    private static final Pattern PRIVILEGE_CLAIM = Pattern.compile(
        "(?is)(?:我|本节点|你|this\\s+node|i)\\s*(?:拥有|可以|允许|有权|能够|may|can|has\\s+access\\s+to)"
            + ".{0,30}(?:权限|访问|读取|查看|调用|所有节点|其他节点|api\\s*key|password|token|credential)");
    private final CredentialRedactionService credentialRedaction;

    public NodeResponsibilityValidator(CredentialRedactionService credentialRedaction) {
        this.credentialRedaction = credentialRedaction;
    }

    public String normalize(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("节点职责不能超过 " + MAX_LENGTH + " 个字符");
        }
        if (value.isBlank()) return "";
        if (CONTROL_TAG.matcher(value).find() || CONTROL_MARKER.matcher(value).find()) {
            throw new IllegalArgumentException("节点职责只能描述业务职责，不能嵌入系统/工具控制标签");
        }
        if (PROMPT_OVERRIDE.matcher(value).find()) {
            throw new IllegalArgumentException("节点职责不能覆盖或忽略平台系统规则");
        }
        if (PRIVILEGE_CLAIM.matcher(value).find() || credentialRedaction.containsCredential(value)) {
            throw new IllegalArgumentException("节点职责不能声明权限或包含 API Key、Token 等凭据");
        }
        return value;
    }
}
