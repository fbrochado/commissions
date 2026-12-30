package demo.reports.domain;

import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/** Ids that sort in the order they were made, so rows with the same timestamp keep a stable order. */
public final class Ids {
  private static final AtomicLong LAST = new AtomicLong();

  private Ids() {}

  public static String next(String prefix) {
    long tick = LAST.updateAndGet(last -> Math.max(last + 1, System.currentTimeMillis() << 12));
    return "%s-%016x%08x".formatted(prefix, tick, ThreadLocalRandom.current().nextInt());
  }
}
