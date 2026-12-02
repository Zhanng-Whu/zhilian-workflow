package com.ainodes.modules.integration.xiaohongshu.application;

import com.fasterxml.jackson.databind.JsonNode;

/** Unknown responses are connection failures, never evidence of logout. */
public final class LoginStatusEvidence {
    public enum Verdict { AUTHENTICATED, NOT_AUTHENTICATED, UNKNOWN }
    private LoginStatusEvidence() {}

    public static Verdict read(JsonNode result) {
        if (result == null || result.isNull() || result.path("isError").asBoolean(false)) return Verdict.UNKNOWN;
        Boolean value = null;
        for (String field : new String[]{"is_logged_in", "loggedIn"}) {
            if (!result.has(field)) continue;
            JsonNode flag = result.get(field);
            if (!flag.isBoolean()) return Verdict.UNKNOWN;
            if (value != null && value != flag.booleanValue()) return Verdict.UNKNOWN;
            value = flag.booleanValue();
        }
        String text = result.isTextual() ? result.textValue() : result.path("text").asText("");
        String first = text.strip().lines().findFirst().orElse("").strip();
        Boolean textValue = switch (first) {
            // Exact first lines emitted by the pinned official MCP connector.
            case "✅ 已登录", "已登录" -> true;
            case "❌ 未登录", "未登录" -> false;
            default -> null;
        };
        if (value != null && textValue != null && !value.equals(textValue)) return Verdict.UNKNOWN;
        if (value == null) value = textValue;
        return value == null ? Verdict.UNKNOWN : value ? Verdict.AUTHENTICATED : Verdict.NOT_AUTHENTICATED;
    }
}
