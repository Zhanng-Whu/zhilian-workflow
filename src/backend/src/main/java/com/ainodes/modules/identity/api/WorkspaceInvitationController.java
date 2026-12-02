package com.ainodes.modules.identity.api;
import com.ainodes.modules.identity.application.*;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.List;
@RestController
@RequestMapping("/api/workspace-invitations")
public class WorkspaceInvitationController {
    private final AuthService auth;private final WorkspaceInvitationService invitations;
    public WorkspaceInvitationController(AuthService auth,WorkspaceInvitationService invitations){this.auth=auth;this.invitations=invitations;}
    @GetMapping public List<WorkspaceInvitationService.InvitationView> inbox(HttpServletRequest request,@RequestParam(required=false) String status){return invitations.inbox(auth.requireAccount(request).getId(),status);}
    @PostMapping("/{id}/accept") public WorkspaceInvitationService.InvitationView accept(HttpServletRequest request,@PathVariable String id){return invitations.accept(id,auth.requireAccount(request).getId());}
    @PostMapping("/{id}/decline") public WorkspaceInvitationService.InvitationView decline(HttpServletRequest request,@PathVariable String id){return invitations.decline(id,auth.requireAccount(request).getId());}
}
