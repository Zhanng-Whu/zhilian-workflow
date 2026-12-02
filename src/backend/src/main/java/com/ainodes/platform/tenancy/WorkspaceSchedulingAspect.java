package com.ainodes.platform.tenancy;
import com.ainodes.modules.identity.application.WorkspaceAccessService;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Aspect @Component @Order(Ordered.HIGHEST_PRECEDENCE)
public class WorkspaceSchedulingAspect {
    private final WorkspaceAccessService spaces;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(WorkspaceSchedulingAspect.class);
    public WorkspaceSchedulingAspect(WorkspaceAccessService spaces) { this.spaces = spaces; }
    @Around("@annotation(com.ainodes.platform.tenancy.WorkspaceScheduled)")
    public Object inEachWorkspace(ProceedingJoinPoint invocation) {
        for (String id : spaces.listActiveWorkspaceIds()) {
            try (var ignored = WorkspaceContext.open(id, null)) { invocation.proceed(); }
            catch (Throwable error) { log.warn("Workspace job failed: workspace={}, job={}, error={}", id,
                invocation.getSignature().getName(), error.getMessage()); }
        }
        return null;
    }
}
