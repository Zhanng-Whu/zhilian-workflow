package com.ainodes.modules.identity.api;

import com.ainodes.modules.identity.application.*;
import com.ainodes.modules.identity.domain.PasswordReset;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/admin")
public class PlatformAdministratorController {
    private final AuthService auth;
    private final WorkspaceAccessService workspaces;
    public PlatformAdministratorController(AuthService auth, WorkspaceAccessService workspaces) { this.auth = auth; this.workspaces = workspaces; }
    public record LegacyClaim(String ownerAccountId, String name, boolean confirmHistoricalDataOwnership) {}
    @GetMapping("/password-reset-requests") public List<PasswordReset> requests(HttpServletRequest request) {
        return auth.listResetRequests(auth.requireAccount(request).getId());
    }
    @PostMapping("/accounts/{id}/password-reset") public AuthService.ResetCredential issue(HttpServletRequest request, @PathVariable String id) {
        return auth.issuePasswordReset(auth.requireRecentAuthentication(request).getId(), id);
    }
    @PostMapping("/accounts/{id}/deactivate") public Map<String, Boolean> deactivate(HttpServletRequest request, @PathVariable String id) {
        auth.administratorDeactivate(auth.requireRecentAuthentication(request).getId(), id); return Map.of("success", true);
    }
    @GetMapping("/accounts") public List<AuthService.RecoveryAccount> accounts(HttpServletRequest request,@RequestParam String username) { return auth.findRecoveryAccount(auth.requireAccount(request).getId(),username); }
    @PostMapping("/accounts/{id}/restore") public Map<String,Boolean> restore(HttpServletRequest request,@PathVariable String id,@RequestBody Map<String,String> body) {
        auth.administratorRestore(auth.requireRecentAuthentication(request).getId(),id,body.get("reason"));return Map.of("success",true);
    }
    @PostMapping("/workspaces/legacy-unassigned/claim") public WorkspaceAccessService.WorkspaceView claim(HttpServletRequest request, @RequestBody LegacyClaim body) {
        if (!body.confirmHistoricalDataOwnership()) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "必须显式确认历史数据所有权");
        return workspaces.claimLegacy(auth.requireRecentAuthentication(request).getId(), body.ownerAccountId(), body.name());
    }
}
