package com.gymmate.identity.internal.application;

import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Fixed-window counters in this instance's memory: what limits requests while Redis is down. */
class LocalRateLimiter {

  /** Bounds the memory a flood of different addresses can take. */
  static final int MAX_KEYS = 50_000;

  private final Map<String, Window> windows = new ConcurrentHashMap<>();

  boolean isAllowed(String key, int limit, Duration window, long now) {
    if (windows.size() >= MAX_KEYS && !windows.containsKey(key)) {
      makeRoom(now);
    }
    return windows.compute(key, (k, w) -> w == null || w.endsAt() <= now
      ? new Window(now + window.toMillis(), 1)
      : new Window(w.endsAt(), Math.min(w.count() + 1, limit + 1))).count() <= limit;
  }

  int size() {
    return windows.size();
  }

  /** Drops finished windows; if none are, a tenth of the rest, so that this stays rare. */
  private synchronized void makeRoom(long now) {
    if (windows.size() < MAX_KEYS) return;
    windows.values().removeIf(w -> w.endsAt() <= now);
    Iterator<String> keys = windows.keySet().iterator();
    while (windows.size() > MAX_KEYS * 9 / 10 && keys.hasNext()) {
      keys.next();
      keys.remove();
    }
  }

  private record Window(long endsAt, int count) {}
}
