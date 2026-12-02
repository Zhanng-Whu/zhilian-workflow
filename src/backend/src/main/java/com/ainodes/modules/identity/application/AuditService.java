package com.ainodes.modules.identity.application;

import com.ainodes.platform.security.CredentialRedactionService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDateTime;
import java.util.*;

/** Append-only identity/control-plane audit. Never pass a raw request body or credentials. */
@Service
public class AuditService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final CredentialRedactionService redaction;
    private final ObjectProvider<WorkspaceAccessService> access;
    public AuditService(JdbcTemplate jdbc, ObjectMapper json, CredentialRedactionService redaction, ObjectProvider<WorkspaceAccessService> access) {
        this.jdbc=jdbc; this.json=json; this.redaction=redaction; this.access=access;
    }
    public record AuditView(String id, String organizationId, String actorAccountId, String subjectAccountId,
                            String action, String targetType, String targetId, Object details, LocalDateTime createdAt) {}
    @Transactional
    public void recordOrganization(String workspaceId, String actorId, String action, String targetType, String targetId, Map<String, ?> details) {
        append(workspaceId, actorId, null, action, targetType, targetId, details);
    }
    @Transactional
    public void recordAccount(String subjectAccountId, String actorId, String action, Map<String, ?> details) {
        append(null, actorId, subjectAccountId, action, "ACCOUNT", subjectAccountId, details);
    }
    private void append(String organizationId, String actorId, String subjectId, String action, String targetType, String targetId, Map<String, ?> details) {
        if (action == null || !action.matches("[A-Za-z0-9_.:-]{1,100}")) throw new IllegalArgumentException("Invalid audit action");
        try {
            String encoded = json.writeValueAsString(sanitize(details == null ? Map.of() : details, 0));
            jdbc.update("INSERT INTO identity_audit_events(id,organization_id,actor_account_id,subject_account_id,action,target_type,target_id,details_json) VALUES(?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), organizationId, actorId, subjectId, action, targetType, targetId, encoded);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) { throw new IllegalArgumentException("Cannot serialize audit metadata", exception); }
    }
    @Transactional(readOnly=true)
    public List<AuditView> listOrganization(String workspaceId, String actorId) {
        access.getObject().requireCapabilityIncludingArchived(workspaceId, actorId, "org.manage");
        return read("organization_id=?", workspaceId);
    }
    @Transactional(readOnly=true)
    public List<AuditView> listAccount(String accountId) {
        return jdbc.query("SELECT * FROM identity_audit_events WHERE organization_id IS NULL AND (subject_account_id=? OR actor_account_id=?) ORDER BY created_at DESC,id DESC LIMIT 100",
            (rs, n) -> new AuditView(rs.getString("id"), null, rs.getString("actor_account_id"), rs.getString("subject_account_id"), rs.getString("action"), rs.getString("target_type"), rs.getString("target_id"), decode(rs.getString("details_json")), rs.getTimestamp("created_at").toLocalDateTime()), accountId, accountId);
    }
    private List<AuditView> read(String condition, String argument) {
        return jdbc.query("SELECT * FROM identity_audit_events WHERE " + condition + " ORDER BY created_at DESC,id DESC LIMIT 100",
            (rs, n) -> new AuditView(rs.getString("id"), rs.getString("organization_id"), rs.getString("actor_account_id"), rs.getString("subject_account_id"), rs.getString("action"), rs.getString("target_type"), rs.getString("target_id"), decode(rs.getString("details_json")), rs.getTimestamp("created_at").toLocalDateTime()), argument);
    }
    private Object decode(String encoded) {
        try { return json.readValue(encoded, Object.class); } catch (Exception ignored) { return Map.of(); }
    }
    Object sanitize(Object value, int depth) {
        if (depth > 3 || value == null) return null;
        if (value instanceof Map<?,?> map) {
            Map<String,Object> clean = new LinkedHashMap<>();
            map.entrySet().stream().limit(20).forEach(entry -> {
                String key = String.valueOf(entry.getKey());
                if (key.length() <= 80 && !key.toLowerCase(Locale.ROOT).matches(".*(password|token|cookie|secret|authorization|credential|api.?key).*"))
                    clean.put(key, sanitize(entry.getValue(), depth+1));
            });
            return clean;
        }
        if (value instanceof Collection<?> values) return values.stream().limit(20).map(item -> sanitize(item, depth+1)).toList();
        if (value instanceof Number || value instanceof Boolean) return value;
        String text = redaction.redact(String.valueOf(value));
        text = text.replaceAll("(?i)bearer\\s+[A-Za-z0-9._~-]+", "Bearer [REDACTED]");
        return text.substring(0, Math.min(500, text.length()));
    }
}
