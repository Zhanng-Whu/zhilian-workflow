package com.ainodes.platform.security;

import org.springframework.stereotype.Service;

import java.util.regex.Pattern;

/** Prevents common credential formats from entering model context or task contracts. */
@Service
public class CredentialRedactionService {

    private static final Pattern BEARER = Pattern.compile(
        "(?i)(authorization\\s*:\\s*bearer\\s+)([^\\s,;]+)");
    private static final Pattern NAMED_SECRET = Pattern.compile(
        "(?i)\\b(api[_ -]?key|access[_ -]?token|refresh[_ -]?token|password|client[_ -]?secret)"
            + "(\\s*[:=]\\s*)((?!\\$\\{|\\{\\{|<|\\[)[^\\s,;\"']{8,})");
    private static final Pattern PROVIDER_KEY = Pattern.compile(
        "(?i)\\b(sk-[a-z0-9_-]{12,})\\b");

    public String redact(String value) {
        if (value == null || value.isBlank()) return value == null ? "" : value;
        String redacted = BEARER.matcher(value).replaceAll("$1[REDACTED]");
        redacted = NAMED_SECRET.matcher(redacted).replaceAll("$1$2[REDACTED]");
        return PROVIDER_KEY.matcher(redacted).replaceAll("[REDACTED_API_KEY]");
    }

    public boolean containsCredential(String value) {
        if (value == null || value.isBlank()) return false;
        return BEARER.matcher(value).find()
            || NAMED_SECRET.matcher(value).find()
            || PROVIDER_KEY.matcher(value).find();
    }
}
