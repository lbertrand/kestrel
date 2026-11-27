package io.kestrel.concurrency;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.jspecify.annotations.Nullable;

/**
 * Zero-preview, Java 25 virtual-thread structured concurrency scope with automatic {@link
 * ScopedValue} context propagation, fail-fast cancellation, deadlines, and guaranteed thread
 * joining on {@link #close()}.
 */
public final class TaskScope implements AutoCloseable {

  private static final AtomicLong THREAD_SEQUENCE = new AtomicLong();

  private enum Policy {
    ALL_OR_FAIL,
    FIRST_SUCCESS
  }

  /**
   * Typed 2-element result returned by {@link #all(Callable, Callable)}.
   *
   * @param first First subtask result.
   * @param second Second subtask result.
   * @param <A> First type.
   * @param <B> Second type.
   */
  public record Tuple2<A, B>(A first, B second) {}

  /**
   * Typed 3-element result returned by {@link #all(Callable, Callable, Callable)}.
   *
   * @param first First subtask result.
   * @param second Second subtask result.
   * @param third Third subtask result.
   * @param <A> First type.
   * @param <B> Second type.
   * @param <C> Third type.
   */
  public record Tuple3<A, B, C>(A first, B second, C third) {}

  /**
   * Typed 4-element result returned by {@link #all(Callable, Callable, Callable, Callable)}.
   *
   * @param first First subtask result.
   * @param second Second subtask result.
   * @param third Third subtask result.
   * @param fourth Fourth subtask result.
   * @param <A> First type.
   * @param <B> Second type.
   * @param <C> Third type.
   * @param <D> Fourth type.
   */
  public record Tuple4<A, B, C, D>(A first, B second, C third, D fourth) {}

  private final Policy policy;
  private final @Nullable Duration timeout;
  private final ScopedBindings scopedBindings = new ScopedBindings();
  private final ReentrantLock lock = new ReentrantLock();
  private final Condition doneCondition = lock.newCondition();
  private final List<VirtualSubtask<?>> subtasks = new ArrayList<>();
  private final AtomicInteger inFlight = new AtomicInteger();
  private final AtomicBoolean forkedAny = new AtomicBoolean();
  private final AtomicBoolean closed = new AtomicBoolean();
  private final AtomicBoolean joined = new AtomicBoolean();
  private final AtomicBoolean terminatedEarly = new AtomicBoolean();
  private final AtomicReference<@Nullable Throwable> firstFailure = new AtomicReference<>();
  private final List<Throwable> raceFailures = new ArrayList<>();
  private volatile boolean hasSuccess;

  private TaskScope(Policy policy, @Nullable Duration timeout) {
    this.policy = policy;
    this.timeout = timeout;
  }

  /**
   * Creates a scope where all forked subtasks must succeed; if any fails, sibling subtasks are
   * cancelled immediately.
   *
   * @return New {@link TaskScope}.
   */
  public static TaskScope allOrFail() {
    return new TaskScope(Policy.ALL_OR_FAIL, null);
  }

  /**
   * Creates an {@link #allOrFail()} scope bounded by {@code timeout}.
   *
   * @param timeout Maximum duration to wait for all subtasks to complete.
   * @return New {@link TaskScope}.
   */
  public static TaskScope allOrFail(Duration timeout) {
    return new TaskScope(Policy.ALL_OR_FAIL, TaskScopeRunner.validateTimeout(timeout));
  }

  /**
   * Creates a scope where the first succeeding subtask wins and all remaining subtasks are
   * cancelled immediately.
   *
   * @return New {@link TaskScope}.
   */
  public static TaskScope firstSuccess() {
    return new TaskScope(Policy.FIRST_SUCCESS, null);
  }

  /**
   * Creates a {@link #firstSuccess()} scope bounded by {@code timeout}.
   *
   * @param timeout Maximum duration to wait for a subtask to succeed.
   * @return New {@link TaskScope}.
   */
  public static TaskScope firstSuccess(Duration timeout) {
    return new TaskScope(Policy.FIRST_SUCCESS, TaskScopeRunner.validateTimeout(timeout));
  }

  /**
   * Runs two tasks concurrently, failing fast if either throws, and returns both results.
   *
   * @param first First task.
   * @param second Second task.
   * @param <A> First result type.
   * @param <B> Second result type.
   * @return {@link Tuple2} containing both results.
   */
  public static <A, B> Tuple2<A, B> all(Callable<A> first, Callable<B> second) {
    return TaskScopeRunner.runAll2(null, first, second);
  }

  /**
   * Runs two tasks concurrently with a deadline, failing fast if either throws.
   *
   * @param timeout Maximum duration to wait.
   * @param first First task.
   * @param second Second task.
   * @param <A> First result type.
   * @param <B> Second result type.
   * @return {@link Tuple2} containing both results.
   */
  public static <A, B> Tuple2<A, B> all(Duration timeout, Callable<A> first, Callable<B> second) {
    return TaskScopeRunner.runAll2(TaskScopeRunner.validateTimeout(timeout), first, second);
  }

  /**
   * Runs three tasks concurrently, failing fast if any throws, and returns all three results.
   *
   * @param first First task.
   * @param second Second task.
   * @param third Third task.
   * @param <A> First result type.
   * @param <B> Second result type.
   * @param <C> Third result type.
   * @return {@link Tuple3} containing all results.
   */
  public static <A, B, C> Tuple3<A, B, C> all(
      Callable<A> first, Callable<B> second, Callable<C> third) {
    return TaskScopeRunner.runAll3(null, first, second, third);
  }

  /**
   * Runs three tasks concurrently with a deadline, failing fast if any throws.
   *
   * @param timeout Maximum duration to wait.
   * @param first First task.
   * @param second Second task.
   * @param third Third task.
   * @param <A> First result type.
   * @param <B> Second result type.
   * @param <C> Third result type.
   * @return {@link Tuple3} containing all results.
   */
  public static <A, B, C> Tuple3<A, B, C> all(
      Duration timeout, Callable<A> first, Callable<B> second, Callable<C> third) {
    return TaskScopeRunner.runAll3(TaskScopeRunner.validateTimeout(timeout), first, second, third);
  }

  /**
   * Runs four tasks concurrently, failing fast if any throws, and returns all four results.
   *
   * @param first First task.
   * @param second Second task.
   * @param third Third task.
   * @param fourth Fourth task.
   * @param <A> First result type.
   * @param <B> Second result type.
   * @param <C> Third result type.
   * @param <D> Fourth result type.
   * @return {@link Tuple4} containing all results.
   */
  public static <A, B, C, D> Tuple4<A, B, C, D> all(
      Callable<A> first, Callable<B> second, Callable<C> third, Callable<D> fourth) {
    return TaskScopeRunner.runAll4(null, first, second, third, fourth);
  }

  /**
   * Runs four tasks concurrently with a deadline, failing fast if any throws.
   *
   * @param timeout Maximum duration to wait.
   * @param first First task.
   * @param second Second task.
   * @param third Third task.
   * @param fourth Fourth task.
   * @param <A> First result type.
   * @param <B> Second result type.
   * @param <C> Third result type.
   * @param <D> Fourth result type.
   * @return {@link Tuple4} containing all results.
   */
  public static <A, B, C, D> Tuple4<A, B, C, D> all(
      Duration timeout,
      Callable<A> first,
      Callable<B> second,
      Callable<C> third,
      Callable<D> fourth) {
    return TaskScopeRunner.runAll4(
        TaskScopeRunner.validateTimeout(timeout), first, second, third, fourth);
  }

  /**
   * Races {@code tasks} concurrently and returns the result of the first one that succeeds,
   * cancelling all remaining tasks immediately.
   *
   * @param tasks Non-empty list of competing tasks.
   * @param <T> Result type.
   * @return Result of the winning task.
   */
  public static <T> T race(List<? extends Callable<T>> tasks) {
    return TaskScopeRunner.runRace(null, tasks);
  }

  /**
   * Races {@code tasks} concurrently up to {@code timeout} and returns the first success.
   *
   * @param timeout Maximum duration to wait for a winner.
   * @param tasks Non-empty list of competing tasks.
   * @param <T> Result type.
   * @return Result of the winning task.
   */
  public static <T> T race(Duration timeout, List<? extends Callable<T>> tasks) {
    return TaskScopeRunner.runRace(TaskScopeRunner.validateTimeout(timeout), tasks);
  }

  /**
   * Maps {@code items} concurrently using virtual threads bounded by {@code maxConcurrency},
   * preserving input order and failing fast on the first error.
   *
   * @param items Input items to map.
   * @param maxConcurrency Maximum number of concurrent executions (must be {@code >= 1}).
   * @param mapper Mapping function.
   * @param <T> Input element type.
   * @param <R> Output element type.
   * @return Immutable list of mapped results in input order.
   */
  public static <T, R> List<R> mapAll(
      List<T> items, int maxConcurrency, ThrowingFunction<T, R> mapper) {
    return TaskScopeRunner.runMapAll(items, maxConcurrency, null, mapper);
  }

  /**
   * Maps {@code items} concurrently with a concurrency limit and deadline, preserving input order.
   *
   * @param items Input items to map.
   * @param maxConcurrency Maximum number of concurrent executions (must be {@code >= 1}).
   * @param timeout Maximum duration for all items to finish.
   * @param mapper Mapping function.
   * @param <T> Input element type.
   * @param <R> Output element type.
   * @return Immutable list of mapped results in input order.
   */
  public static <T, R> List<R> mapAll(
      List<T> items, int maxConcurrency, Duration timeout, ThrowingFunction<T, R> mapper) {
    return TaskScopeRunner.runMapAll(
        items, maxConcurrency, TaskScopeRunner.validateTimeout(timeout), mapper);
  }

  /**
   * Registers an additional {@link ScopedValue} (for example {@code SecurityContext.CURRENT}) to be
   * inherited by all subtasks forked from this scope.
   *
   * @param key Scoped value key to capture from the current thread if bound.
   * @param <V> Scoped value type.
   * @return This scope for chaining.
   */
  public <V> TaskScope inherit(ScopedValue<V> key) {
    if (closed.get()) {
      throw new IllegalStateException("TaskScope is already closed");
    }
    if (forkedAny.get()) {
      throw new IllegalStateException("inherit() must be called before fork()");
    }
    scopedBindings.capture(key);
    return this;
  }

  /**
   * Forks {@code task} onto a new virtual thread bound to the captured {@link ScopedValue}
   * bindings.
   *
   * @param task Callable to execute concurrently.
   * @param <T> Subtask result type.
   * @return Handle to the forked {@link Subtask}.
   */
  public <T> Subtask<T> fork(Callable<T> task) {
    Objects.requireNonNull(task, "task must not be null");
    if (closed.get()) {
      throw new IllegalStateException("TaskScope is already closed");
    }
    if (joined.get()) {
      throw new IllegalStateException("Cannot fork after join() has been called");
    }
    forkedAny.set(true);
    VirtualSubtask<T> subtask = new VirtualSubtask<>();
    lock.lock();
    try {
      subtasks.add(subtask);
    } finally {
      lock.unlock();
    }
    if (terminatedEarly.get()) {
      subtask.cancel();
      return subtask;
    }
    inFlight.incrementAndGet();
    long id = THREAD_SEQUENCE.incrementAndGet();
    Thread thread =
        Thread.ofVirtual()
            .name("kestrel-task-", id)
            .unstarted(() -> scopedBindings.runInScope(() -> executeSubtask(subtask, task)));
    subtask.setThread(thread);
    thread.start();
    return subtask;
  }

  /**
   * Waits for all subtasks (or the first success in {@link #firstSuccess()} mode) until completion
   * or deadline expiration. All running subtasks are cancelled and joined before any exception is
   * thrown.
   *
   * @return This {@link TaskScope} for fluent access.
   */
  public TaskScope join() {
    if (closed.get()) {
      throw new IllegalStateException("TaskScope is already closed");
    }
    joined.set(true);
    boolean timedOut = awaitCompletion();
    if (timedOut) {
      cancelAllSubtasks();
      awaitAllThreadsQuietly();
      throw new ScopeTimeoutException(Objects.requireNonNull(timeout));
    }
    awaitAllThreadsQuietly();
    throwIfFailed();
    return this;
  }

  /** Cancels any still-running subtasks and waits for all spawned virtual threads to exit. */
  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) {
      return;
    }
    cancelAllSubtasks();
    awaitAllThreadsQuietly();
  }

  private <T> void executeSubtask(VirtualSubtask<T> subtask, Callable<T> task) {
    try {
      T value = task.call();
      if (subtask.completeSuccess(value)) {
        onSubtaskSuccess();
      }
    } catch (Throwable t) {
      if (subtask.completeFailure(t)) {
        onSubtaskFailure(t);
      }
    } finally {
      if (inFlight.decrementAndGet() == 0) {
        signalDone();
      }
    }
  }

  private void onSubtaskSuccess() {
    hasSuccess = true;
    if (policy == Policy.FIRST_SUCCESS && terminatedEarly.compareAndSet(false, true)) {
      cancelAllSubtasks();
      signalDone();
    }
  }

  private void onSubtaskFailure(Throwable error) {
    if (policy == Policy.ALL_OR_FAIL) {
      firstFailure.compareAndSet(null, error);
      if (terminatedEarly.compareAndSet(false, true)) {
        cancelAllSubtasks();
        signalDone();
      }
      return;
    }
    lock.lock();
    try {
      raceFailures.add(error);
    } finally {
      lock.unlock();
    }
  }

  private boolean awaitCompletion() {
    long deadlineNanos = timeout != null ? System.nanoTime() + timeout.toNanos() : 0L;
    lock.lock();
    try {
      while (inFlight.get() > 0 && !terminatedEarly.get()) {
        if (timeout == null) {
          doneCondition.await();
        } else {
          long remaining = deadlineNanos - System.nanoTime();
          if (remaining <= 0L) {
            return true;
          }
          if (!doneCondition.await(remaining, java.util.concurrent.TimeUnit.NANOSECONDS)) {
            return inFlight.get() > 0 && !terminatedEarly.get();
          }
        }
      }
      return false;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      cancelAllSubtasks();
      throw new ScopeException("TaskScope interrupted while waiting for subtasks", e);
    } finally {
      lock.unlock();
    }
  }

  private void signalDone() {
    lock.lock();
    try {
      doneCondition.signalAll();
    } finally {
      lock.unlock();
    }
  }

  private void cancelAllSubtasks() {
    terminatedEarly.set(true);
    for (VirtualSubtask<?> subtask : snapshotSubtasks()) {
      subtask.cancel();
    }
  }

  private void awaitAllThreadsQuietly() {
    TaskScopeRunner.awaitAllThreadsQuietly(snapshotSubtasks());
  }

  private List<VirtualSubtask<?>> snapshotSubtasks() {
    lock.lock();
    try {
      return List.copyOf(subtasks);
    } finally {
      lock.unlock();
    }
  }

  private void throwIfFailed() {
    if (policy == Policy.ALL_OR_FAIL) {
      Throwable failure = firstFailure.get();
      if (failure != null) {
        throw TaskScopeRunner.propagate(failure);
      }
      return;
    }
    if (!hasSuccess) {
      ScopeException aggregate = new ScopeException("All subtasks in race failed");
      lock.lock();
      try {
        for (Throwable failure : raceFailures) {
          aggregate.addSuppressed(failure);
        }
      } finally {
        lock.unlock();
      }
      throw aggregate;
    }
  }
}
