package com.ainodes.modules.identity.api;

import com.ainodes.modules.identity.application.AuthService;
import com.ainodes.modules.identity.application.WorkspaceAccessService;
import com.ainodes.platform.tenancy.WorkspaceContext;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import java.util.List;

/** Compatibility endpoint for node responsibility pickers: current members only. */
@RestController
@RequestMapping("/api/accounts")
public class AccountController {
    private final WorkspaceAccessService workspaces;
    private final AuthService auth;
    public AccountController(WorkspaceAccessService workspaces, AuthService auth) { this.workspaces = workspaces; this.auth = auth; }
    @GetMapping
    public List<WorkspaceAccessService.MemberView> getAll(HttpServletRequest request) {
        return workspaces.listMembers(WorkspaceContext.requireWorkspaceId(), auth.requireAccount(request).getId());
    }
}
