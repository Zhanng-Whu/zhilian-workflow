package com.ainodes.platform.tenancy;

import org.springframework.jdbc.datasource.DelegatingDataSource;
import javax.sql.DataSource;
import java.lang.reflect.*;
import java.sql.*;
import java.util.Objects;

/** Applies RLS to every ORM and JDBC connection, including native SQL and ID lookups. */
public final class WorkspaceDataSource extends DelegatingDataSource {
    public WorkspaceDataSource(DataSource target) { super(target); }
    @Override public Connection getConnection() throws SQLException { ExecutionFence.check(); return scoped(super.getConnection()); }
    @Override public Connection getConnection(String user, String password) throws SQLException {
        ExecutionFence.check();
        return scoped(super.getConnection(user, password));
    }
    private Connection scoped(Connection raw) throws SQLException {
        String workspace = WorkspaceContext.workspaceId();
        try {
            try (Statement statement = raw.createStatement()) {
                statement.execute("SET ROLE cowoker_runtime");
                statement.execute("DO $$ BEGIN IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname=current_user AND (rolsuper OR rolbypassrls)) THEN RAISE EXCEPTION 'Unsafe runtime database role'; END IF; END $$");
            }
            try (PreparedStatement statement = raw.prepareStatement("SELECT set_config('app.workspace_id', ?, false)")) {
                statement.setString(1, workspace == null ? "" : workspace);
                statement.execute();
            }
        } catch (SQLException e) { raw.close(); throw e; }
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
            (proxy, method, args) -> {
                String name = method.getName();
                if (name.equals("close")) {
                    try {
                        if (!raw.getAutoCommit()) raw.rollback();
                        try (Statement statement = raw.createStatement()) {
                            statement.execute("RESET app.workspace_id");
                            statement.execute("RESET ROLE");
                        }
                        if (!raw.getAutoCommit()) raw.commit();
                    } finally { raw.close(); }
                    return null;
                }
                if ((name.startsWith("prepare") || name.equals("createStatement"))
                        && !Objects.equals(workspace, WorkspaceContext.workspaceId()))
                    throw new SQLException("工作空间不能在数据库事务中途切换");
                // Do not expose an unguarded pooled connection through unwrap.
                if (name.equals("unwrap") && args[0] == Connection.class) return proxy;
                try { return method.invoke(raw, args); }
                catch (InvocationTargetException e) { throw e.getCause(); }
            });
    }
}
