package com.ainodes.platform.web;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.LongSupplier;

/** Fixed windows from first request; never evict a live counter to admit a new identity. */
final class BoundedRateWindow {
    enum Result { ALLOWED, LIMITED, FULL }
    private static final long WINDOW_MS = 60_000;
    private record Expiry(String key, long at) {}
    private static final class Counter { int count; }
    private final Map<String, Counter> counters = new HashMap<>();
    private final PriorityQueue<Expiry> expiries = new PriorityQueue<>(Comparator.comparingLong(Expiry::at));
    private final int maximum;
    private final LongSupplier clock;

    BoundedRateWindow(int maximum, LongSupplier clock) { this.maximum = maximum; this.clock = clock; }

    synchronized Result take(String key, int limit) {
        long now = clock.getAsLong();
        while (!expiries.isEmpty() && expiries.peek().at() <= now) counters.remove(expiries.remove().key());
        Counter counter = counters.get(key);
        if (counter == null) {
            if (counters.size() >= maximum) return Result.FULL;
            counter = new Counter(); counters.put(key, counter); expiries.add(new Expiry(key, now + WINDOW_MS));
        }
        if (counter.count >= limit) return Result.LIMITED;
        counter.count++;
        return Result.ALLOWED;
    }
}
