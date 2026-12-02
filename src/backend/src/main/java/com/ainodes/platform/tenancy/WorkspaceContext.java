package com.ainodes.platform.tenancy;

import java.util.Objects;

/** Explicit scope for one request/job. Never inherited by pooled threads. */
public final class WorkspaceContext {
    private record State(String workspaceId, String accountId) {}
    private static final ThreadLocal<State> CURRENT = new ThreadLocal<>();
    private WorkspaceContext() {}
    public static String workspaceId() { return CURRENT.get() == null ? null : CURRENT.get().workspaceId(); }
    public static String accountId() { return CURRENT.get() == null ? null : CURRENT.get().accountId(); }
    public static String requireWorkspaceId() {
        String id = workspaceId();
        if (id == null || id.isBlank()) throw new IllegalStateException("当前操作缺少工作空间");
        return id;
    }
    public static Scope open(String workspaceId, String accountId) {
        if (workspaceId == null || !workspaceId.matches("[A-Za-z0-9_-]{1,100}"))
            throw new IllegalArgumentException("无效的工作空间标识");
        State previous = CURRENT.get();
        if (org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()
                && !Objects.equals(workspaceId(), workspaceId))
            throw new IllegalStateException("数据库事务中不能切换工作空间");
        CURRENT.set(new State(workspaceId, accountId));
        return () -> { if (previous == null) CURRENT.remove(); else CURRENT.set(previous); };
    }
    public static void run(String workspaceId, Runnable action) {
        try (Scope ignored = open(workspaceId, null)) { action.run(); }
    }
    public static Runnable capture(Runnable action) {
        String workspace = requireWorkspaceId();
        String account = accountId();
        return () -> { try (Scope ignored = open(workspace, account)) { action.run(); } };
    }
    public static void requireSame(String workspaceId) {
        if (!Objects.equals(requireWorkspaceId(), workspaceId))
            throw new SecurityException("资源不属于当前工作空间");
    }
    public interface Scope extends AutoCloseable { @Override void close(); }
}
