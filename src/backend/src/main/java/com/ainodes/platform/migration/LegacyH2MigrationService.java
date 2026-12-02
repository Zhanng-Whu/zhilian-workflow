package com.ainodes.platform.migration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Service
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LegacyH2MigrationService implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(LegacyH2MigrationService.class);
    private static final String MARKER = "legacy-h2-to-postgresql-v1";
    private static final List<String> TABLES = List.of(
        "accounts", "auth_sessions", "nodes", "edges", "edge_blocks", "work_tasks",
        "messages", "artifacts", "memory_facts", "execution_runs", "context_snapshots"
    );

    private final JdbcTemplate target;
    @Value("${legacy-h2.migration-enabled:false}") private boolean enabled;
    @Value("${legacy-h2.path:./data/ainodes}") private String legacyPath;

    public LegacyH2MigrationService(JdbcTemplate target) { this.target = target; }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws Exception {
        if (!enabled) return;
        throwUnsupportedAutomaticImport();
        if (markerExists()) return;
        Path databaseFile = Path.of(legacyPath + ".mv.db").toAbsolutePath().normalize();
        if (!Files.isRegularFile(databaseFile)) {
            log.info("未发现旧 H2 文件，跳过一次性导入: {}", databaseFile);
            return;
        }
        if (!targetIsEmpty()) {
            throw new IllegalStateException("检测到旧 H2 数据，但 PostgreSQL 已有业务数据。为避免覆盖，已停止自动导入；请先备份并人工合并。");
        }

        String url = "jdbc:h2:file:" + Path.of(legacyPath).toAbsolutePath().normalize()
            + ";ACCESS_MODE_DATA=r;FILE_LOCK=NO;IFEXISTS=TRUE";
        int imported = 0;
        try (Connection source = DriverManager.getConnection(url, "sa", "")) {
            for (String table : TABLES) imported += copyTable(source, table);
        }
        mark("已从 " + databaseFile + " 导入 " + imported + " 行");
        log.info("旧 H2 数据迁移完成: rows={}, source={}", imported, databaseFile);
    }

    private void throwUnsupportedAutomaticImport() {
        throw new IllegalStateException("多空间版本禁止在线自动导入 H2；请先在隔离数据库按迁移手册离线转换，备份后升级并显式认领历史空间");
    }
    private int copyTable(Connection source, String table) throws SQLException {
        if (!sourceTableExists(source, table)) return 0;
        Set<String> targetColumns = target.queryForList("""
            SELECT column_name FROM information_schema.columns
            WHERE table_schema='public' AND table_name=? ORDER BY ordinal_position
            """, String.class, table).stream().collect(Collectors.toCollection(LinkedHashSet::new));
        int copied = 0;
        try (Statement statement = source.createStatement();
             ResultSet rows = statement.executeQuery("SELECT * FROM " + table)) {
            ResultSetMetaData metadata = rows.getMetaData();
            List<Integer> indexes = new ArrayList<>();
            List<String> columns = new ArrayList<>();
            for (int i = 1; i <= metadata.getColumnCount(); i++) {
                String column = metadata.getColumnLabel(i).toLowerCase(Locale.ROOT);
                if (targetColumns.contains(column)) {
                    indexes.add(i);
                    columns.add(column);
                }
            }
            if (columns.isEmpty()) return 0;
            String sql = "INSERT INTO " + table + " (" + String.join(",", columns) + ") VALUES ("
                + columns.stream().map(c -> "?").collect(Collectors.joining(",")) + ")";
            while (rows.next()) {
                Object[] values = new Object[indexes.size()];
                for (int i = 0; i < indexes.size(); i++) values[i] = portableValue(rows.getObject(indexes.get(i)));
                target.update(sql, values);
                copied++;
            }
        }
        return copied;
    }

    private Object portableValue(Object value) throws SQLException {
        if (value instanceof Clob clob) {
            try (Reader reader = clob.getCharacterStream()) {
                StringBuilder text = new StringBuilder();
                char[] buffer = new char[8192];
                int read;
                while ((read = reader.read(buffer)) >= 0) text.append(buffer, 0, read);
                return text.toString();
            } catch (Exception e) {
                throw new SQLException("读取旧 H2 CLOB 失败", e);
            }
        }
        return value;
    }

    private boolean sourceTableExists(Connection connection, String table) throws SQLException {
        try (ResultSet result = connection.getMetaData().getTables(null, null, table.toUpperCase(Locale.ROOT), new String[]{"TABLE"})) {
            return result.next();
        }
    }

    private boolean targetIsEmpty() {
        Long count = target.queryForObject("SELECT (SELECT count(*) FROM nodes) + (SELECT count(*) FROM messages) + (SELECT count(*) FROM accounts)", Long.class);
        return count == null || count == 0;
    }

    private boolean markerExists() {
        Integer count = target.queryForObject("SELECT count(*) FROM data_migration_markers WHERE migration_key=?", Integer.class, MARKER);
        return count != null && count > 0;
    }

    private void mark(String details) {
        target.update("INSERT INTO data_migration_markers (migration_key, completed_at, details) VALUES (?, ?, ?)",
            MARKER, LocalDateTime.now(), details.length() <= 2000 ? details : details.substring(0, 2000));
    }
}
