package com.ainodes.modules.identity.api;
import com.ainodes.modules.identity.application.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.*;
@RestController
@RequestMapping("/api/workspaces")
public class TeamWorkspaceController {
    private final WorkspaceAccessService workspaces; private final AuthService auth;
    private final WorkspaceInvitationService invitations; private final AuditService audit;
    public TeamWorkspaceController(WorkspaceAccessService workspaces,AuthService auth,WorkspaceInvitationService invitations,AuditService audit) { this.workspaces=workspaces;this.auth=auth;this.invitations=invitations;this.audit=audit; }
    public record SpaceBody(String name,String description,String iconUrl,String requestId) {}
    public record MemberBody(String username,String role,Set<String> capabilities,String requestId,Integer expiresInDays) {}
    @GetMapping public List<WorkspaceAccessService.WorkspaceView> list(HttpServletRequest request,@RequestParam(defaultValue="false") boolean includeArchived) { return workspaces.listForAccount(accountId(request),includeArchived); }
    @PostMapping public WorkspaceAccessService.WorkspaceView create(HttpServletRequest request,@RequestBody SpaceBody body) { return workspaces.create(accountId(request),body.name(),body.description(),body.iconUrl(),body.requestId()); }
    @PatchMapping("/{id}") public WorkspaceAccessService.WorkspaceView update(HttpServletRequest request,@PathVariable String id,@RequestBody Map<String,Object> body) { return workspaces.update(id,accountId(request),body); }
    @DeleteMapping("/{id}") public Map<String,Boolean> archive(HttpServletRequest request,@PathVariable String id) { workspaces.archive(id,accountId(request));return Map.of("success",true); }
    @PostMapping("/{id}/restore") public WorkspaceAccessService.WorkspaceView restore(HttpServletRequest request,@PathVariable String id) { return workspaces.restore(id,accountId(request)); }
    @GetMapping("/{id}/members") public List<WorkspaceAccessService.MemberView> members(HttpServletRequest request,@PathVariable String id) { return workspaces.listMembers(id,accountId(request)); }
    @PostMapping({"/{id}/members","/{id}/invitations"}) public WorkspaceInvitationService.InvitationView invite(HttpServletRequest request,@PathVariable String id,@RequestBody MemberBody body) {
        if(body.capabilities()!=null && body.capabilities().contains("publication.approve")) auth.requireRecentAuthentication(request);
        return invitations.invite(id,accountId(request),body.username(),body.role(),body.capabilities(),body.requestId(),body.expiresInDays());
    }
    @GetMapping("/{id}/invitations") public List<WorkspaceInvitationService.InvitationView> invitations(HttpServletRequest request,@PathVariable String id) { return invitations.listOrganization(id,accountId(request)); }
    @PostMapping("/{id}/invitations/{invitationId}/revoke") public WorkspaceInvitationService.InvitationView revoke(HttpServletRequest request,@PathVariable String id,@PathVariable String invitationId) { return invitations.revoke(id,invitationId,accountId(request)); }
    @PatchMapping("/{id}/members/{targetId}") public WorkspaceAccessService.MemberView changeRole(HttpServletRequest request,@PathVariable String id,@PathVariable String targetId,@RequestBody MemberBody body) {
        if(body.capabilities()!=null && body.capabilities().contains("publication.approve")) auth.requireRecentAuthentication(request);
        return workspaces.changeRole(id,accountId(request),targetId,body.role(),body.capabilities());
    }
    @DeleteMapping("/{id}/members/{targetId}") public Map<String,Boolean> removeMember(HttpServletRequest request,@PathVariable String id,@PathVariable String targetId) { workspaces.removeMember(id,accountId(request),targetId);return Map.of("success",true); }
    @GetMapping("/{id}/audit") public List<AuditService.AuditView> audit(HttpServletRequest request,@PathVariable String id) { return audit.listOrganization(id,accountId(request)); }
    private String accountId(HttpServletRequest request) { return auth.requireAccount(request).getId(); }
}
