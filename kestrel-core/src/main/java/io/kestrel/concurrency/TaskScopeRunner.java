package io.kestrel.concurrency;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;

import org.jspecify.annotations.Nullable;

/** Package-private execution helpers backing {@link TaskScope} static convenience methods. */
final class TaskScopeRunner {

  private TaskScopeRunner() {}

  static <A, B> TaskScope.Tuple2<A, B> runAll2(
      @Nullable Duration timeout, Callable<A> first, Callable<B> second) {
    try (TaskScope scope = timeout == null ? TaskScope.allOrFail() : TaskScope.allOrFail(timeout)) {
      Subtask<A> a = scope.fork(first);
      Subtask<B> b = scope.fork(second);
      scope.join();
      return new TaskScope.Tuple2<>(a.get(), b.get());
    }
  }

  static <A, B, C> TaskScope.Tuple3<A, B, C> runAll3(
      @Nullable Duration timeout, Callable<A> first, Callable<B> second, Callable<C> third) {
    try (TaskScope scope = timeout == null ? TaskScope.allOrFail() : TaskScope.allOrFail(timeout)) {
      Subtask<A> a = scope.fork(first);
      Subtask<B> b = scope.fork(second);
      Subtask<C> c = scope.fork(third);
      scope.join();
      return new TaskScope.Tuple3<>(a.get(), b.get(), c.get());
    }
  }

  static <A, B, C, D> TaskScope.Tuple4<A, B, C, D> runAll4(
      @Nullable Duration timeout,
      Callable<A> first,
      Callable<B> second,
      Callable<C> third,
      Callable<D> fourth) {
    try (TaskScope scope = timeout == null ? TaskScope.allOrFail() : TaskScope.allOrFail(timeout)) {
      Subtask<A> a = scope.fork(first);
      Subtask<B> b = scope.fork(second);
      Subtask<C> c = scope.fork(third);
      Subtask<D> d = scope.fork(fourth);
      scope.join();
      return new TaskScope.Tuple4<>(a.get(), b.get(), c.get(), d.get());
    }
  }

  static <T> T runRace(@Nullable Duration timeout, List<? extends Callable<T>> tasks) {
    Objects.requireNonNull(tasks, "tasks must not be null");
    if (tasks.isEmpty()) {
      throw new IllegalArgumentException("tasks must not be empty");
    }
    try (TaskScope scope =
        timeout == null ? TaskScope.firstSuccess() : TaskScope.firstSuccess(timeout)) {
      List<Subtask<T>> handles = new ArrayList<>(tasks.size());
      for (Callable<T> task : tasks) {
        handles.add(scope.fork(task));
      }
      scope.join();
      for (Subtask<T> handle : handles) {
        if (handle.state() == Subtask.State.SUCCESS) {
          return handle.get();
        }
      }
      throw new ScopeException("No subtask succeeded");
    }
  }

  static <T, R> List<R> runMapAll(
      List<T> items,
      int maxConcurrency,
      @Nullable Duration timeout,
      ThrowingFunction<T, R> mapper) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(mapper, "mapper must not be null");
    if (maxConcurrency <= 0) {
      throw new IllegalArgumentException("maxConcurrency must be positive: " + maxConcurrency);
    }
    int size = items.size();
    if (size == 0) {
      return List.of();
    }
    int workers = Math.min(maxConcurrency, size);
    AtomicInteger nextIndex = new AtomicInteger();
    @SuppressWarnings("unchecked")
    R[] results = (R[]) new Object[size];
    try (TaskScope scope = timeout == null ? TaskScope.allOrFail() : TaskScope.allOrFail(timeout)) {
      for (int w = 0; w < workers; w++) {
        scope.fork(
            () -> {
              while (!Thread.currentThread().isInterrupted()) {
                int idx = nextIndex.getAndIncrement();
                if (idx >= size) {
                  return null;
                }
                results[idx] = mapper.apply(items.get(idx));
              }
              return null;
            });
      }
      scope.join();
      return Collections.unmodifiableList(Arrays.asList(results));
    }
  }

  static void awaitAllThreadsQuietly(List<VirtualSubtask<?>> snapshot) {
    boolean interrupted = false;
    for (VirtualSubtask<?> subtask : snapshot) {
      Thread thread = subtask.thread();
      if (thread == null) {
        continue;
      }
      while (true) {
        try {
          thread.join();
          break;
        } catch (InterruptedException e) {
          interrupted = true;
        }
      }
    }
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  static Duration validateTimeout(Duration timeout) {
    Objects.requireNonNull(timeout, "timeout must not be null");
    if (timeout.isNegative() || timeout.isZero()) {
      throw new IllegalArgumentException("timeout must be positive: " + timeout);
    }
    return timeout;
  }

  static RuntimeException propagate(Throwable failure) {
    if (failure instanceof RuntimeException runtime) {
      return runtime;
    }
    if (failure instanceof Error error) {
      throw error;
    }
    return new ScopeException(failure);
  }
}
