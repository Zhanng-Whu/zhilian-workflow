package com.ainodes.platform.tenancy;
import java.util.function.BooleanSupplier;
public final class ExecutionFence {
    private static final ThreadLocal<BooleanSupplier> VALID = new ThreadLocal<>();
    private ExecutionFence() {}
    public static void install(BooleanSupplier valid) { VALID.set(valid); }
    public static void clear() { VALID.remove(); }
    public static void check() {
        BooleanSupplier valid = VALID.get();
        if (valid != null && (Thread.currentThread().isInterrupted() || !valid.getAsBoolean()))
            throw new java.util.concurrent.CancellationException("任务已停止或执行租约已失效");
    }
}
