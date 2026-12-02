package com.ainodes.modules.workspace.application;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.springframework.core.Ordered;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Restore live files if their metadata transaction rolls back. The workspace
 * storage lease remains held until completion. Immutable snapshots are retained. */
final class TransactionalFileWriter {
    private static final Object RESOURCE = new Object();
    private TransactionalFileWriter() {}

    @SuppressWarnings("unchecked")
    static void write(Path path, byte[] content) throws IOException {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            Map<Path, byte[]> originals = (Map<Path, byte[]>) TransactionSynchronizationManager.getResource(RESOURCE);
            if (originals == null) {
                originals = new LinkedHashMap<>();
                Map<Path, byte[]> captured = originals;
                TransactionSynchronizationManager.bindResource(RESOURCE, originals);
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public int getOrder() { return Ordered.HIGHEST_PRECEDENCE; }
                    @Override public void afterCompletion(int status) {
                        try {
                            if (status != STATUS_COMMITTED) {
                                for (var entry : captured.entrySet()) {
                                    if (entry.getValue() == null) Files.deleteIfExists(entry.getKey());
                                    else Files.write(entry.getKey(), entry.getValue());
                                }
                            }
                        } catch (IOException failure) {
                            throw new IllegalStateException("数据库回滚后文件恢复失败，需要人工核对", failure);
                        } finally {
                            TransactionSynchronizationManager.unbindResourceIfPossible(RESOURCE);
                        }
                    }
                });
            }
            if (!originals.containsKey(path)) originals.put(path, Files.exists(path) ? Files.readAllBytes(path) : null);
        }
        Files.write(path, content);
    }
}
