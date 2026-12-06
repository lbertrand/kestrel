package io.kestrel.httpclient;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.jspecify.annotations.Nullable;

/**
 * Lock-free, thread-safe circuit breaker state machine ({@code CLOSED -> OPEN -> HALF_OPEN}) using
 * {@link AtomicReference} CAS transitions and {@link Clock} injection for deterministic testing.
 */
public final class CircuitBreaker {

  /** Circuit breaker states. */
  public enum State {
    CLOSED,
    OPEN,
    HALF_OPEN
  }

  /**
   * Immutable snapshot of {@link CircuitBreaker} metrics.
   *
   * @param state Current state.
   * @param failureCount Total recorded failures.
   * @param consecutiveFailures Consecutive failures in the current closed window.
   * @param rejectedCount Total calls rejected while open or half-open saturated.
   */
  public record Metrics(
      State state, long failureCount, int consecutiveFailures, long rejectedCount) {}

  private final String name;
  private final int failureThreshold;
  private final Duration openDuration;
  private final int halfOpenMaxCalls;
  private final Clock clock;
  private final AtomicReference<Snapshot> stateRef;
  private final AtomicLong totalFailures = new AtomicLong();
  private final AtomicLong rejectedCount = new AtomicLong();

  private CircuitBreaker(Builder builder) {
    this.name = builder.name;
    this.failureThreshold = builder.failureThreshold;
    this.openDuration = builder.openDuration;
    this.halfOpenMaxCalls = builder.halfOpenMaxCalls;
    this.clock = builder.clock;
    this.stateRef = new AtomicReference<>(Snapshot.closed(0L, 0));
  }

  /** Starts building a {@link CircuitBreaker} with the given non-blank name. */
  public static Builder builder(String name) {
    return new Builder(name);
  }

  /** Returns the logical circuit breaker name. */
  public String name() {
    return name;
  }

  /** Returns the consecutive failure count required to trip to {@link State#OPEN}. */
  public int failureThreshold() {
    return failureThreshold;
  }

  /** Returns the duration the circuit remains {@link State#OPEN} before {@link State#HALF_OPEN}. */
  public Duration openDuration() {
    return openDuration;
  }

  /** Returns the maximum concurrent probe calls permitted in {@link State#HALF_OPEN}. */
  public int halfOpenMaxCalls() {
    return halfOpenMaxCalls;
  }

  /** Returns the current {@link State}, advancing {@code OPEN -> HALF_OPEN} when elapsed. */
  public State state() {
    return currentSnapshot().state();
  }

  /** Returns a point-in-time {@link Metrics} snapshot. */
  public Metrics metrics() {
    Snapshot snap = currentSnapshot();
    return new Metrics(
        snap.state(), totalFailures.get(), snap.consecutiveFailures(), rejectedCount.get());
  }

  /** Resets the circuit breaker to {@link State#CLOSED} with zero consecutive failures. */
  public void reset() {
    stateRef.updateAndGet(cur -> Snapshot.closed(cur.generation() + 1L, 0));
  }

  long beforeCall() {
    Instant now = clock.instant();
    while (true) {
      Snapshot current = stateRef.get();
      if (current.state() == State.CLOSED) {
        return current.generation();
      }
      if (current.state() == State.OPEN) {
        Instant reopenAt = Objects.requireNonNull(current.openedAt()).plus(openDuration);
        if (now.isBefore(reopenAt)) {
          rejectedCount.incrementAndGet();
          throw new CircuitOpenException(name, Duration.between(now, reopenAt));
        }
        long nextGen = current.generation() + 1L;
        if (stateRef.compareAndSet(current, Snapshot.halfOpen(nextGen, 1, 0))) {
          return nextGen;
        }
      } else {
        if (current.halfOpenInFlight() + current.halfOpenSuccesses() >= halfOpenMaxCalls) {
          rejectedCount.incrementAndGet();
          throw new CircuitOpenException(name, Duration.ZERO);
        }
        Snapshot next =
            Snapshot.halfOpen(
                current.generation(), current.halfOpenInFlight() + 1, current.halfOpenSuccesses());
        if (stateRef.compareAndSet(current, next)) {
          return current.generation();
        }
      }
    }
  }

  void recordSuccess() {
    recordSuccess(stateRef.get().generation());
  }

  void recordSuccess(long generation) {
    while (true) {
      Snapshot current = stateRef.get();
      if (current.generation() != generation) {
        return;
      }
      if (current.state() == State.CLOSED) {
        if (current.consecutiveFailures() == 0
            || stateRef.compareAndSet(current, Snapshot.closed(current.generation(), 0))) {
          return;
        }
      } else if (current.state() == State.HALF_OPEN) {
        int newSuccesses = current.halfOpenSuccesses() + 1;
        int remainingInFlight = Math.max(0, current.halfOpenInFlight() - 1);
        Snapshot next =
            newSuccesses >= halfOpenMaxCalls
                ? Snapshot.closed(current.generation() + 1L, 0)
                : Snapshot.halfOpen(current.generation(), remainingInFlight, newSuccesses);
        if (stateRef.compareAndSet(current, next)) {
          return;
        }
      } else {
        return;
      }
    }
  }

  void recordFailure() {
    recordFailure(stateRef.get().generation());
  }

  void recordFailure(long generation) {
    totalFailures.incrementAndGet();
    Instant now = clock.instant();
    while (true) {
      Snapshot current = stateRef.get();
      if (current.generation() != generation) {
        return;
      }
      if (current.state() == State.CLOSED) {
        int nextFailures = current.consecutiveFailures() + 1;
        Snapshot next =
            nextFailures >= failureThreshold
                ? Snapshot.open(current.generation() + 1L, now)
                : Snapshot.closed(current.generation(), nextFailures);
        if (stateRef.compareAndSet(current, next)) {
          return;
        }
      } else if (current.state() == State.HALF_OPEN) {
        if (stateRef.compareAndSet(current, Snapshot.open(current.generation() + 1L, now))) {
          return;
        }
      } else {
        return;
      }
    }
  }

  void releaseHalfOpenPermit(long generation) {
    while (true) {
      Snapshot current = stateRef.get();
      if (current.generation() != generation
          || current.state() != State.HALF_OPEN
          || current.halfOpenInFlight() == 0) {
        return;
      }
      Snapshot next =
          Snapshot.halfOpen(
              current.generation(), current.halfOpenInFlight() - 1, current.halfOpenSuccesses());
      if (stateRef.compareAndSet(current, next)) {
        return;
      }
    }
  }

  private Snapshot currentSnapshot() {
    Instant now = clock.instant();
    while (true) {
      Snapshot current = stateRef.get();
      if (current.state() != State.OPEN) {
        return current;
      }
      Instant reopenAt = Objects.requireNonNull(current.openedAt()).plus(openDuration);
      if (now.isBefore(reopenAt)) {
        return current;
      }
      Snapshot halfOpen = Snapshot.halfOpen(current.generation() + 1L, 0, 0);
      if (stateRef.compareAndSet(current, halfOpen)) {
        return halfOpen;
      }
    }
  }

  private record Snapshot(
      long generation,
      State state,
      int consecutiveFailures,
      @Nullable Instant openedAt,
      int halfOpenInFlight,
      int halfOpenSuccesses) {

    static Snapshot closed(long generation, int consecutiveFailures) {
      return new Snapshot(generation, State.CLOSED, consecutiveFailures, null, 0, 0);
    }

    static Snapshot open(long generation, Instant openedAt) {
      return new Snapshot(generation, State.OPEN, 0, openedAt, 0, 0);
    }

    static Snapshot halfOpen(long generation, int inFlight, int successes) {
      return new Snapshot(generation, State.HALF_OPEN, 0, null, inFlight, successes);
    }
  }

  /** Fluent builder for {@link CircuitBreaker}. */
  public static final class Builder {

    private final String name;
    private int failureThreshold = 5;
    private Duration openDuration = Duration.ofSeconds(30);
    private int halfOpenMaxCalls = 1;
    private Clock clock = Clock.systemUTC();

    private Builder(String name) {
      Objects.requireNonNull(name, "name must not be null");
      if (name.isBlank()) {
        throw new IllegalArgumentException("name must not be blank");
      }
      this.name = name.trim();
    }

    /** Sets the consecutive failures required to open the circuit ({@code >= 1}). */
    public Builder failureThreshold(int failureThreshold) {
      if (failureThreshold < 1) {
        throw new IllegalArgumentException("failureThreshold must be >= 1: " + failureThreshold);
      }
      this.failureThreshold = failureThreshold;
      return this;
    }

    /** Sets the strictly positive duration the circuit remains open. */
    public Builder openDuration(Duration openDuration) {
      Objects.requireNonNull(openDuration, "openDuration must not be null");
      if (openDuration.isZero() || openDuration.isNegative()) {
        throw new IllegalArgumentException("openDuration must be positive");
      }
      this.openDuration = openDuration;
      return this;
    }

    /** Sets the maximum concurrent probe calls allowed in {@link State#HALF_OPEN}. */
    public Builder halfOpenMaxCalls(int halfOpenMaxCalls) {
      if (halfOpenMaxCalls < 1) {
        throw new IllegalArgumentException("halfOpenMaxCalls must be >= 1: " + halfOpenMaxCalls);
      }
      this.halfOpenMaxCalls = halfOpenMaxCalls;
      return this;
    }

    /** Sets the {@link Clock} used for open-duration tracking (defaults to UTC system clock). */
    public Builder clock(Clock clock) {
      this.clock = Objects.requireNonNull(clock, "clock must not be null");
      return this;
    }

    /** Builds the {@link CircuitBreaker}. */
    public CircuitBreaker build() {
      return new CircuitBreaker(this);
    }
  }
}
