package com.ainodes.modules.identity.api;

import com.ainodes.modules.identity.domain.Account;
import com.ainodes.modules.identity.application.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    @Autowired private AuthService authService;
    @Autowired private com.ainodes.modules.identity.application.AuditService audit;

    @PostMapping("/register")
    public ResponseEntity<?> register(HttpServletRequest request,@RequestBody Map<String, Object> body) {
        AuthService.AuthResult result = authService.register(
                text(body.get("username")),
                raw(body.get("password")),
                text(body.get("name")),
                text(body.get("email")),request
            );
        return ResponseEntity.ok(authPayload(result));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(HttpServletRequest request,@RequestBody Map<String, Object> body) {
        AuthService.AuthResult result = authService.login(
                text(body.get("username")),
                raw(body.get("password")),request
            );
        return ResponseEntity.ok(authPayload(result));
    }

    @GetMapping("/me")
    public ResponseEntity<?> me(HttpServletRequest request) {
        return authService.authenticate(request)
            .<ResponseEntity<?>>map(account -> ResponseEntity.ok(Map.of("account", account)))
            .orElseGet(() -> ResponseEntity.status(401).body(Map.of("error", "未登录或会话已过期")));
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(HttpServletRequest request) {
        authService.logout(request);
        return ResponseEntity.ok(Map.of("success", true));
    }

    @PostMapping("/password/change")
    public Map<String, Object> changePassword(HttpServletRequest request, @RequestBody Map<String, Object> body) {
        authService.changePassword(authService.requireAccount(request).getId(), raw(body.get("currentPassword")), raw(body.get("newPassword")));
        return Map.of("success", true, "sessionsRevoked", true);
    }

    @GetMapping("/audit")
    public java.util.List<com.ainodes.modules.identity.application.AuditService.AuditView> audit(HttpServletRequest request) { return audit.listAccount(authService.requireAccount(request).getId()); }

    @GetMapping("/sessions")
    public java.util.List<AuthService.SessionView> sessions(HttpServletRequest request) { return authService.listSessions(request); }
    @DeleteMapping("/sessions/{id}")
    public Map<String,Object> revokeSession(HttpServletRequest request,@PathVariable String id) {
        return Map.of("success",true,"currentSessionRevoked",authService.revokeSession(request,id));
    }
    @PostMapping("/reauthenticate")
    public Map<String,Object> reauthenticate(HttpServletRequest request,@RequestBody Map<String,Object> body) {
        authService.reauthenticate(request,raw(body.get("password")));return Map.of("success",true,"validForSeconds",300);
    }

    @PostMapping("/sessions/revoke")
    public Map<String, Object> revokeSessions(HttpServletRequest request) {
        authService.revokeSessions(authService.requireAccount(request).getId());
        return Map.of("success", true, "sessionsRevoked", true);
    }

    @PostMapping("/account/deactivate")
    public Map<String, Object> deactivate(HttpServletRequest request, @RequestBody Map<String, Object> body) {
        authService.deactivate(authService.requireAccount(request).getId(), raw(body.get("currentPassword")));
        return Map.of("success", true, "sessionsRevoked", true);
    }

    @PostMapping("/password/forgot")
    public Map<String, Object> forgot(@RequestBody Map<String, Object> body) {
        authService.requestPasswordReset(text(body.get("username")));
        return Map.of("success", true, "message", "如账户存在，找回申请已受理。请联系平台管理员核验身份并获取一次性重置凭证。");
    }

    @PostMapping("/password/reset")
    public Map<String, Object> reset(@RequestBody Map<String, Object> body) {
        authService.resetPassword(text(body.get("token")), raw(body.get("newPassword")));
        return Map.of("success", true, "sessionsRevoked", true);
    }

    private Map<String, Object> authPayload(AuthService.AuthResult result) {
        Account account = result.account();
        return Map.of(
            "account", account,
            "token", result.token(),
            "expiresAt", result.expiresAt().toString()
        );
    }

    private String text(Object value) {
        return value == null ? "" : String.valueOf(value).trim();
    }

    private String raw(Object value) { return value == null ? "" : String.valueOf(value); }
}
