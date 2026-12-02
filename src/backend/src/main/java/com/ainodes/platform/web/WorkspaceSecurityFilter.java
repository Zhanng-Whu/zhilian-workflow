package com.ainodes.platform.web;

import com.ainodes.modules.identity.application.AuthService;
import com.ainodes.modules.identity.application.WorkspaceAccessService;
import com.ainodes.modules.identity.domain.Account;
import com.ainodes.platform.tenancy.WorkspaceContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class WorkspaceSecurityFilter extends OncePerRequestFilter {
    private static final Set<String> PUBLIC_AUTH = Set.of("/api/auth/login", "/api/auth/register",
        "/api/auth/password/forgot", "/api/auth/password/reset");
    private static final Pattern ASSET = Pattern.compile("^/api/integrations/xiaohongshu/assets/([A-Za-z0-9_-]{1,100})/([A-Za-z0-9_-]{20,200})$");
    private static final Pattern SPACE_PATH = Pattern.compile("^/api/workspaces/([A-Za-z0-9_-]{1,100})(?:/.*)?$");
    private static final Pattern PUBLIC_PAGE = Pattern.compile("^/api/public/pages/[a-z0-9-]{1,100}(?:/assets/[A-Za-z0-9_-]{1,100})?$");
    private final AuthService auth;
    private final WorkspaceAccessService spaces;
    private final ObjectMapper json;
    public WorkspaceSecurityFilter(AuthService auth, WorkspaceAccessService spaces, ObjectMapper json) {
        this.auth = auth; this.spaces = spaces; this.json = json;
    }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                              FilterChain chain) throws ServletException, IOException {
        String path = request.getServletPath();
        if (path.startsWith("/api/")) response.setHeader("Cache-Control", "no-store");
        if (!path.startsWith("/api/") || "OPTIONS".equals(request.getMethod()) || PUBLIC_AUTH.contains(path)) {
            chain.doFilter(request, response); return;
        }
        if ("GET".equals(request.getMethod()) && PUBLIC_PAGE.matcher(path).matches()) {
            auth.authenticate(request).ifPresent(account -> request.setAttribute("currentAccount", account));
            chain.doFilter(request,response);return;
        }
        var asset = ASSET.matcher(path);
        if ("GET".equals(request.getMethod()) && asset.matches()) {
            try (var ignored = WorkspaceContext.open(asset.group(1), null)) { chain.doFilter(request, response); }
            return;
        }
        Account account = auth.authenticate(request).orElse(null);
        if (account == null) { error(response, 401, "未登录或会话已过期"); return; }
        request.setAttribute("currentAccount", account);
        if (path.startsWith("/api/personal/") || path.equals("/api/pages") || path.startsWith("/api/pages/")
                || path.equals("/api/workspace-invitations") || path.startsWith("/api/workspace-invitations/")) {
            chain.doFilter(request,response);return;
        }
        if (("POST".equals(request.getMethod()) && path.matches("/api/workspaces/[A-Za-z0-9_-]{1,100}/restore"))
                || ("GET".equals(request.getMethod()) && path.matches("/api/workspaces/[A-Za-z0-9_-]{1,100}/audit"))) {
            chain.doFilter(request,response);return; // The service validates archived ownership itself.
        }
        String workspaceId = request.getHeader("X-Workspace-Id");
        var spacePath = SPACE_PATH.matcher(path);
        if (spacePath.matches()) workspaceId = spacePath.group(1);
        else if (path.startsWith("/api/auth/") || path.equals("/api/workspaces") || path.startsWith("/api/admin/")) {
            chain.doFilter(request, response); return;
        }
        if (workspaceId == null || workspaceId.isBlank()) { error(response, 400, "请先选择工作空间"); return; }
        try {
            var member = spaces.requireMember(workspaceId, account.getId());
            boolean write = !Set.of("GET", "HEAD", "OPTIONS").contains(request.getMethod());
            if (write && "READER".equals(member.getRole())) throw new SecurityException("只读成员不能修改或执行");
            if (write && (path.matches("/api/nodes(?:/[^/]+)?") || path.startsWith("/api/edges")
                    || path.startsWith("/api/canvas") || path.equals("/api/board"))) spaces.requireCapability(workspaceId, account.getId(), "board.edit");
            if (write && (path.matches("/api/nodes/[^/]+/(trigger|messages)") || path.startsWith("/api/human-requests/") || path.matches("/api/messages/[^/]+/(approve|reject)")))
                spaces.requireCapability(workspaceId,account.getId(),"task.run");
            if (write && path.matches("/api/nodes/[^/]+/artifacts(?:/.*)?")) spaces.requireCapability(workspaceId,account.getId(),"task.run");
            if (write && path.matches("/api/integrations/xiaohongshu/[^/]+/login/.*")) {
                spaces.requireCapability(workspaceId,account.getId(),"integration.manage");
                if (path.endsWith("/reset")) auth.requireRecentAuthentication(request);
            }
            if (write && path.matches("/api/integrations/xiaohongshu/(?:reply-)?drafts/[^/]+/(?:reject|approve-and-publish|approve-and-send|reconcile)")) {
                spaces.requireCapability(workspaceId,account.getId(),"publication.approve");
                if (!path.endsWith("/reject")) auth.requireRecentAuthentication(request);
            }
            if (write && path.startsWith("/api/integrations/xiaohongshu/") && ("PATCH".equals(request.getMethod()) || path.endsWith("/drafts")))
                spaces.requireCapability(workspaceId,account.getId(),"task.run");
            if (path.startsWith("/api/debug") && !"ADMIN".equals(account.getRole()))
                throw new SecurityException("需要平台管理员权限");
            request.setAttribute("currentWorkspaceMember", member);
        } catch (org.springframework.web.server.ResponseStatusException e) { error(response,e.getStatusCode().value(),e.getReason()==null?"操作未授权":e.getReason());return; }
        catch (RuntimeException e) { error(response, 403, "无权访问此组织或执行该操作"); return; }
        try (var ignored = WorkspaceContext.open(workspaceId, account.getId())) {
            chain.doFilter(request, response);
        }
    }
    private void error(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status); response.setContentType("application/json;charset=UTF-8");
        json.writeValue(response.getWriter(), Map.of("error", message));
    }
}
