package io.kestrel.concurrency;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.jspecify.annotations.Nullable;

/** Internal {@link Subtask} implementation backed by a virtual thread. */
final class VirtualSubtask<T> implements Subtask<T> {

  private final AtomicReference<State> state = new AtomicReference<>(State.RUNNING);
  private final AtomicReference<@Nullable Thread> thread = new AtomicReference<>();
  private volatile @Nullable T result;
  private volatile @Nullable Throwable failure;

  @Override
  public State state() {
    return state.get();
  }

  @Override
  @SuppressWarnings("NullAway")
  public T get() {
    return switch (state.get()) {
      case SUCCESS -> result;
      case RUNNING ->
          throw new IllegalStateException("Subtask has not completed yet; call join() first");
      case FAILED -> {
        Throwable cause = failure;
        if (cause instanceof RuntimeException runtime) {
          throw runtime;
        }
        if (cause instanceof Error error) {
          throw error;
        }
        throw new ScopeException("Subtask failed", cause);
      }
      case CANCELLED -> throw new ScopeException("Subtask was cancelled");
    };
  }

  @Override
  public Optional<Throwable> exception() {
    if (state.get() != State.FAILED) {
      return Optional.empty();
    }
    Throwable err = failure;
    return err != null ? Optional.of(err) : Optional.empty();
  }

  void setThread(Thread virtualThread) {
    this.thread.set(virtualThread);
    if (state.get() == State.CANCELLED) {
      virtualThread.interrupt();
    }
  }

  @Nullable Thread thread() {
    return thread.get();
  }

  boolean completeSuccess(T value) {
    this.result = value;
    return state.compareAndSet(State.RUNNING, State.SUCCESS);
  }

  boolean completeFailure(Throwable error) {
    this.failure = error;
    return state.compareAndSet(State.RUNNING, State.FAILED);
  }

  void cancel() {
    if (state.compareAndSet(State.RUNNING, State.CANCELLED)) {
      Thread t = thread.get();
      if (t != null) {
        t.interrupt();
      }
    }
  }
}
