package io.kestrel.concurrency;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Virtual-thread-friendly, lock-free concurrency limiter bounding the number of simultaneous
 * in-flight executions without pinning carrier threads.
 */
public final class Bulkhead {

  private final String name;
  private final int maxConcurrent;
  private final Duration maxWait;
  private final Semaphore semaphore;
  private final AtomicLong rejectedCount = new AtomicLong();

  private Bulkhead(String name, int maxConcurrent, Duration maxWait) {
    this.name = name;
    this.maxConcurrent = maxConcurrent;
    this.maxWait = maxWait;
    this.semaphore = new Semaphore(maxConcurrent);
  }

  /**
   * Creates a fail-fast {@link Bulkhead} ({@code maxWait = Duration.ZERO}).
   *
   * @param name Non-blank logical bulkhead name.
   * @param maxConcurrent Maximum simultaneous executions ({@code >= 1}).
   * @return A new {@link Bulkhead}.
   */
  public static Bulkhead of(String name, int maxConcurrent) {
    return of(name, maxConcurrent, Duration.ZERO);
  }

  /**
   * Creates a {@link Bulkhead} that waits up to {@code maxWait} for a permit before rejecting with
   * {@link BulkheadFullException}.
   *
   * @param name Non-blank logical bulkhead name.
   * @param maxConcurrent Maximum simultaneous executions ({@code >= 1}).
   * @param maxWait Non-negative wait timeout ({@link Duration#ZERO} for fail-fast).
   * @return A new {@link Bulkhead}.
   */
  public static Bulkhead of(String name, int maxConcurrent, Duration maxWait) {
    Objects.requireNonNull(name, "name must not be null");
    if (name.isBlank()) {
      throw new IllegalArgumentException("name must not be blank");
    }
    if (maxConcurrent < 1) {
      throw new IllegalArgumentException("maxConcurrent must be >= 1: " + maxConcurrent);
    }
    Objects.requireNonNull(maxWait, "maxWait must not be null");
    if (maxWait.isNegative()) {
      throw new IllegalArgumentException("maxWait must be non-negative: " + maxWait);
    }
    return new Bulkhead(name.trim(), maxConcurrent, maxWait);
  }

  /**
   * Executes {@code action} under a bulkhead permit, throwing {@link BulkheadFullException} if no
   * permit is available within {@link #maxWait()}.
   *
   * @param action Action to execute.
   * @param <T> Return type.
   * @return Result of {@code action}.
   */
  public <T> T execute(Callable<T> action) {
    Objects.requireNonNull(action, "action must not be null");
    acquirePermit();
    try {
      return action.call();
    } catch (RuntimeException e) {
      throw e;
    } catch (Exception e) {
      throw new RuntimeException(e);
    } finally {
      semaphore.release();
    }
  }

  /**
   * Executes {@code action} under a bulkhead permit, throwing {@link BulkheadFullException} if no
   * permit is available within {@link #maxWait()}.
   *
   * @param action Action to execute.
   */
  public void executeVoid(Runnable action) {
    Objects.requireNonNull(action, "action must not be null");
    acquirePermit();
    try {
      action.run();
    } finally {
      semaphore.release();
    }
  }

  /** Returns the logical bulkhead name. */
  public String name() {
    return name;
  }

  /** Returns the configured maximum concurrency limit. */
  public int maxConcurrent() {
    return maxConcurrent;
  }

  /** Returns the configured maximum wait duration for a permit. */
  public Duration maxWait() {
    return maxWait;
  }

  /** Returns the number of currently available permits. */
  public int availablePermits() {
    return semaphore.availablePermits();
  }

  /** Returns the approximate number of currently active executions. */
  public int activeCount() {
    return Math.max(0, maxConcurrent - semaphore.availablePermits());
  }

  /** Returns the total number of executions rejected due to saturation. */
  public long rejectedCount() {
    return rejectedCount.get();
  }

  private void acquirePermit() {
    boolean acquired;
    if (maxWait.isZero()) {
      acquired = semaphore.tryAcquire();
    } else {
      try {
        long nanos;
        try {
          nanos = maxWait.toNanos();
        } catch (ArithmeticException overflow) {
          nanos = Long.MAX_VALUE;
        }
        acquired = semaphore.tryAcquire(nanos, TimeUnit.NANOSECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new ScopeException("Interrupted while waiting for bulkhead '" + name + "' permit", e);
      }
    }
    if (!acquired) {
      rejectedCount.incrementAndGet();
      throw new BulkheadFullException(name, maxConcurrent);
    }
  }
}
