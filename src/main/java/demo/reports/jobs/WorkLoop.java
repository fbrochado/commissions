package demo.reports.jobs;

import java.time.Duration;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Repeats a step on its own thread. The step says how long to wait before the next one. */
final class WorkLoop {
  private static final Logger LOG = LoggerFactory.getLogger(WorkLoop.class);
  private static final Duration AFTER_ERROR = Duration.ofSeconds(1);

  private final String name;
  private final Supplier<Duration> step;
  private final ReentrantLock lock = new ReentrantLock();
  private final Condition changed = lock.newCondition();
  private boolean paused;
  private boolean busy;
  private Thread thread;

  WorkLoop(String name, Supplier<Duration> step) {
    this.name = name;
    this.step = step;
  }

  void start() {
    lock.lock();
    try {
      if (thread == null) thread = Thread.ofPlatform().name(name).daemon().start(this::run);
    } finally { lock.unlock(); }
  }

  /** Lets the step in hand finish; what a longer one leaves behind, its lease recovers. */
  void stop() {
    Thread stopping;
    lock.lock();
    try {
      stopping = thread;
      thread = null;
      changed.signalAll();
    } finally { lock.unlock(); }
    if (stopping == null) return;
    try { stopping.join(Duration.ofSeconds(20)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
  }

  boolean isRunning() {
    lock.lock();
    try { return thread != null; } finally { lock.unlock(); }
  }

  /** Returns once no step is running. */
  void pause() {
    lock.lock();
    try {
      paused = true;
      while (busy) changed.awaitUninterruptibly();
    } finally { lock.unlock(); }
  }

  void resume() {
    lock.lock();
    try {
      paused = false;
      changed.signalAll();
    } finally { lock.unlock(); }
  }

  private void run() {
    while (begin()) {
      Duration wait = AFTER_ERROR;
      try {
        wait = step.get();
      } catch (RuntimeException e) {
        LOG.warn("{} will try again", name, e);
      } finally {
        end(wait);
      }
    }
  }

  private boolean begin() {
    lock.lock();
    try {
      while (paused && thread == Thread.currentThread()) changed.awaitUninterruptibly();
      busy = thread == Thread.currentThread();
      return busy;
    } finally { lock.unlock(); }
  }

  private void end(Duration wait) {
    lock.lock();
    try {
      busy = false;
      changed.signalAll();
      long left = wait.toNanos();
      while (left > 0 && !paused && thread == Thread.currentThread()) left = changed.awaitNanos(left);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } finally { lock.unlock(); }
  }
}
