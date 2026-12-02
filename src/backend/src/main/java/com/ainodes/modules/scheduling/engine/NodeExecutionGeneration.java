package com.ainodes.modules.scheduling.engine;

import com.ainodes.platform.tenancy.WorkspaceContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.List;

/** PostgreSQL is authoritative; Redis only accelerates fencing inside a running worker. */
@Service
public class NodeExecutionGeneration {
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    public NodeExecutionGeneration(JdbcTemplate jdbc, StringRedisTemplate redis) { this.jdbc=jdbc; this.redis=redis; }
    public String current(String nodeId) {
        List<Long> rows = jdbc.queryForList("SELECT stop_generation FROM nodes WHERE id=?", Long.class, nodeId);
        return rows.isEmpty() ? "-1" : String.valueOf(rows.get(0));
    }
    public void advance(String nodeId) {
        Long next = jdbc.queryForObject("UPDATE nodes SET stop_generation=stop_generation+1 WHERE id=? RETURNING stop_generation", Long.class, nodeId);
        String key = key(nodeId);
        Runnable publish = () -> {
            // Commit notifications can arrive out of order on different replicas.
            try { redis.execute(new DefaultRedisScript<Long>("local old=tonumber(redis.call('GET',KEYS[1]) or '-1'); if tonumber(ARGV[1])>old then redis.call('SET',KEYS[1],ARGV[1]) end; return 1", Long.class), List.of(key), String.valueOf(next)); }
            catch (RuntimeException error) { org.slf4j.LoggerFactory.getLogger(getClass()).warn("停止代次已持久化，Redis不可用；运行监控将从数据库停止任务"); }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() { @Override public void afterCommit() { publish.run(); } });
        } else publish.run();
    }
    public boolean cachedMatches(String nodeId, String expected) {
        // Do not query JDBC here: this method is itself invoked by the datasource fence.
        String value=redis.opsForValue().get(key(nodeId));
        return value == null || expected.equals(value);
    }
    private String key(String nodeId) { return "cowoker:workspace:"+WorkspaceContext.requireWorkspaceId()+":stop-generation:"+nodeId; }
}
