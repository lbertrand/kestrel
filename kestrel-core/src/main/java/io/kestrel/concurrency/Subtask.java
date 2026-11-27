package io.kestrel.concurrency;

import java.util.Optional;

/**
 * Handle to a concurrent subtask forked inside a {@link TaskScope}.
 *
 * @param <T> Subtask result type.
 */
public interface Subtask<T> {

  /** Lifecycle state of a {@link Subtask}. */
  enum State {
    /** Subtask has not finished yet. */
    RUNNING,
    /** Subtask completed normally and produced a result. */
    SUCCESS,
    /** Subtask threw an exception. */
    FAILED,
    /** Subtask was cancelled before completing normally. */
    CANCELLED
  }

  /**
   * Returns the current execution state of this subtask.
   *
   * @return Current {@link State}.
   */
  State state();

  /**
   * Returns the result of a {@link State#SUCCESS} subtask.
   *
   * @return Subtask result.
   * @throws IllegalStateException If the subtask is still {@link State#RUNNING}.
   * @throws ScopeException If the subtask {@link State#FAILED} or was {@link State#CANCELLED}.
   */
  T get();

  /**
   * Returns the exception thrown by this subtask when in {@link State#FAILED}.
   *
   * @return Optional failure cause.
   */
  Optional<Throwable> exception();
}
