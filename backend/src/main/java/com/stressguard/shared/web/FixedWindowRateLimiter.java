package com.stressguard.shared.web;

import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Counts requests per key in fixed time windows. It lives in the memory of ONE application instance: with
 * several instances each has its own counters (a shared store such as Redis comes in a later phase).
 * Used for the sign-in endpoints (per client address) and for the analysis (per person).
 */
public final class FixedWindowRateLimiter {

    public record Decision(boolean allowed, long retryAfterSeconds) {
    }

    private record Window(long startMillis, int count) {
    }

    private static final int MAX_KEYS = 50_000;

    private final int limit;
    private final long windowMillis;
    private final LongSupplier clock;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public FixedWindowRateLimiter(int limit, long windowMillis, LongSupplier clock) {
        this.limit = limit;
        this.windowMillis = windowMillis;
        this.clock = clock;
    }

    public Decision hit(String key) {
        long now = clock.getAsLong();
        if (windows.size() > MAX_KEYS) {
            windows.values().removeIf(w -> now - w.startMillis() >= windowMillis);
        }
        Window window = windows.compute(key, (k, old) ->
                old == null || now - old.startMillis() >= windowMillis ? new Window(now, 1) : new Window(old.startMillis(), old.count() + 1));
        long retryAfter = Math.max(1, (window.startMillis() + windowMillis - now + 999) / 1000);
        return new Decision(window.count() <= limit, retryAfter);
    }
}
