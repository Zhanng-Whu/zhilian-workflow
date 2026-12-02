package com.ainodes.modules.identity.application;

import com.ainodes.modules.identity.domain.WorkspaceMember;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Full explicit grants override defaults; role ceilings always apply. Reader is never writable. */
public final class CapabilityPolicy {
    public static final Set<String> ALL = Set.of("board.edit", "task.run", "task.stop.own", "task.stop.any", "integration.manage", "publication.approve", "member.manage", "org.manage");
    private static final Set<String> MEMBER_MAX = Set.of("board.edit", "task.run", "task.stop.own", "integration.manage", "publication.approve");
    private static final Map<String, Set<String>> DEFAULTS = Map.of(
        "OWNER", Set.of("board.edit", "task.run", "task.stop.own", "task.stop.any", "integration.manage", "member.manage", "org.manage"),
        "ADMIN", Set.of("board.edit", "task.run", "task.stop.own", "member.manage", "org.manage"),
        "MEMBER", Set.of("task.run", "task.stop.own"), "READER", Set.of());
    private static final ObjectMapper JSON = new ObjectMapper();
    private CapabilityPolicy() {}
    public static Set<String> defaults(String role) { return DEFAULTS.getOrDefault(role, Set.of()); }
    public static Set<String> effective(WorkspaceMember member) {
        if (member == null || "READER".equals(member.getRole())) return Set.of();
        if (member.getCapabilitiesJson() == null) return defaults(member.getRole());
        try {
            Set<String> grants = JSON.readValue(member.getCapabilitiesJson(), new TypeReference<Set<String>>() {});
            return validate(member.getRole(), grants);
        } catch (Exception ignored) { return Set.of(); } // Invalid persisted policy fails closed.
    }
    public static Set<String> validate(String role, Collection<String> capabilities) {
        if (!DEFAULTS.containsKey(role)) throw bad("无效的组织角色");
        if (capabilities == null) return defaults(role);
        Set<String> grants = new TreeSet<>();
        for (String capability : capabilities) {
            if (capability == null || !ALL.contains(capability)) throw bad("无效的动作权限");
            grants.add(capability);
        }
        Set<String> ceiling = "READER".equals(role) ? Set.of() : "MEMBER".equals(role) ? MEMBER_MAX : ALL;
        if (!ceiling.containsAll(grants)) throw bad("该基础角色不允许所选动作权限");
        if ("OWNER".equals(role) && !grants.containsAll(Set.of("member.manage", "org.manage"))) throw bad("所有者必须保留组织和成员管理权限");
        return Collections.unmodifiableSet(grants);
    }
    public static String encode(String role, Collection<String> grants) {
        if (grants == null) return null;
        try { return JSON.writeValueAsString(validate(role, grants)); }
        catch (com.fasterxml.jackson.core.JsonProcessingException exception) { throw new IllegalArgumentException(exception); }
    }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
}
