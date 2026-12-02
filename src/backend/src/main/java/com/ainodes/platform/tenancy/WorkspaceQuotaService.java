package com.ainodes.platform.tenancy;

import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

@Service
public class WorkspaceQuotaService {
    private final JdbcTemplate jdbc;
    private final StringRedisTemplate redis;
    private final TransactionTemplate transactions;
    private final ThreadLocal<Map<String, HeldStorage>> storageLocks = ThreadLocal.withInitial(HashMap::new);
    private static final class HeldStorage {
        final String token; int references; boolean deferred;
        HeldStorage(String token) { this.token = token; }
    }
    private static final DefaultRedisScript<Long> ACQUIRE = new DefaultRedisScript<>(
        "redis.call('zremrangebyscore',KEYS[1],'-inf',ARGV[1]); if redis.call('zcard',KEYS[1]) >= tonumber(ARGV[2]) then return 0 end; redis.call('zadd',KEYS[1],ARGV[3],ARGV[4]); redis.call('pexpire',KEYS[1],ARGV[5]); return 1", Long.class);
    private static final DefaultRedisScript<Long> UNLOCK = new DefaultRedisScript<>(
        "if redis.call('get',KEYS[1]) == ARGV[1] then return redis.call('del',KEYS[1]) else return 0 end", Long.class);
    public WorkspaceQuotaService(JdbcTemplate jdbc, StringRedisTemplate redis, PlatformTransactionManager manager) {
        this.jdbc = jdbc; this.redis = redis; this.transactions = new TransactionTemplate(manager);
    }
    public AutoCloseable tryExecutionSlot(int maxSeconds) {
        String id = WorkspaceContext.requireWorkspaceId();
        Integer limit = jdbc.queryForObject("SELECT max_concurrent_tasks FROM team_workspaces WHERE id=? AND status='ACTIVE'", Integer.class, id);
        long now = System.currentTimeMillis(), ttl = (Math.max(60, maxSeconds) + 60L) * 1000;
        String key = "cowoker:workspace:" + id + ":executions", token = UUID.randomUUID().toString();
        Long result = redis.execute(ACQUIRE, List.of(key), String.valueOf(now), String.valueOf(limit),
            String.valueOf(now + ttl), token, String.valueOf(ttl));
        return Long.valueOf(1).equals(result) ? () -> redis.opsForZSet().remove(key, token) : null;
    }
    public long reserveModelTokens(long amount) {
        ExecutionFence.check();
        String id = WorkspaceContext.requireWorkspaceId();
        long reserved = Math.max(1, amount);
        return transactions.execute(status -> {
            jdbc.update("INSERT INTO workspace_resource_usage(workspace_id) VALUES (?) ON CONFLICT DO NOTHING", id);
            int changed = jdbc.update("""
                UPDATE workspace_resource_usage u SET reserved_model_tokens=reserved_model_tokens+?,updated_at=now()
                FROM team_workspaces w WHERE u.workspace_id=? AND w.id=u.workspace_id AND w.status='ACTIVE'
                AND u.reserved_model_tokens+u.completed_model_tokens+? <= w.model_token_limit
                """, reserved, id, reserved);
            if (changed != 1) throw new IllegalStateException("工作空间模型用量额度不足，请联系空间所有者调整额度");
            return reserved;
        });
    }
    public void settleModelTokens(long reserved, long actual) {
        jdbc.update("""
            UPDATE workspace_resource_usage SET reserved_model_tokens=GREATEST(0,reserved_model_tokens-?),
            completed_model_tokens=completed_model_tokens+?,updated_at=now() WHERE workspace_id=?
            """, reserved, Math.max(0, actual), WorkspaceContext.requireWorkspaceId());
    }
    public StorageLease storageWrite(Path directory, long additionalBytes) {
        ExecutionFence.check();
        String id = WorkspaceContext.requireWorkspaceId();
        String key = "cowoker:workspace:" + id + ":storage-write", token = UUID.randomUUID().toString();
        HeldStorage held = storageLocks.get().get(key);
        if (held == null) {
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(3);
            while (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, token, Duration.ofMinutes(10)))) {
                ExecutionFence.check();
                if (System.nanoTime() >= deadline) throw new IllegalStateException("工作空间正在写入文件，请稍后重试");
                try { Thread.sleep(50); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); throw new java.util.concurrent.CancellationException("文件写入等待已停止"); }
            }
            held = new HeldStorage(token); storageLocks.get().put(key, held);
        }
        held.references++;
        StorageLease lease = new StorageLease(key, held);
        try { assertStorageCapacity(directory, additionalBytes); return lease; }
        catch (RuntimeException e) { lease.close(); throw e; }
    }

    public long storageBytes(Path directory) {
        long snapshots = jdbc.queryForObject("SELECT COALESCE(SUM(octet_length(snapshot_bytes)),0) FROM publication_assets", Long.class);
        if ("legacy-unassigned".equals(WorkspaceContext.workspaceId())) {
            return snapshots + jdbc.queryForList("SELECT id FROM nodes", String.class).stream()
                .map(directory::resolve).mapToLong(this::directoryBytes).sum();
        }
        return snapshots + directoryBytes(directory);
    }
    private long directoryBytes(Path directory) {
        if (!Files.exists(directory) || Files.isSymbolicLink(directory)) return 0;
        try (var paths = Files.walk(directory)) {
            return paths.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                .mapToLong(p -> { try { return Files.size(p); } catch (java.io.IOException e) { throw new IllegalStateException(e); } }).sum();
        } catch (java.io.IOException e) { throw new IllegalStateException("无法核对空间存储用量", e); }
    }
    public void assertStorageCapacity(Path directory, long additionalBytes) {
        Long limit = jdbc.queryForObject("SELECT storage_limit_bytes FROM team_workspaces WHERE id=? AND status='ACTIVE'", Long.class, WorkspaceContext.requireWorkspaceId());
        if (storageBytes(directory) + Math.max(0, additionalBytes) > limit)
            throw new IllegalStateException("工作空间存储额度已用尽");
    }
    public Map<String,Object> usage(Path directory) {
        Map<String,Object> data = new LinkedHashMap<>();
        data.put("storageBytes", storageBytes(directory));
        data.put("model", jdbc.queryForList("SELECT reserved_model_tokens,completed_model_tokens FROM workspace_resource_usage WHERE workspace_id=?", WorkspaceContext.requireWorkspaceId()));
        return data;
    }
    public final class StorageLease implements AutoCloseable {
        private final String key;
        private final HeldStorage held;
        private boolean closed;
        StorageLease(String key, HeldStorage held) { this.key=key; this.held=held; }
        @Override public void close() {
            if (closed) return;
            closed = true;
            if (--held.references > 0 || held.deferred) return;
            if (org.springframework.transaction.support.TransactionSynchronizationManager.isSynchronizationActive()) {
                held.deferred = true;
                org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCompletion(int status) { release(); }
                    });
            } else release();
        }
        private void release() {
            try { redis.execute(UNLOCK, List.of(key), held.token); }
            finally {
                storageLocks.get().remove(key);
                if (storageLocks.get().isEmpty()) storageLocks.remove();
            }
        }
    }
}
