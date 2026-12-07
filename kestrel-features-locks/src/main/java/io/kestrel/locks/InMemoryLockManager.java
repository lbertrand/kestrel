package io.kestrel.locks;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

/**
 * Lock-free CAS {@link LockManager} backed by {@link ConcurrentHashMap} and monotonic fencing
 * tokens, suitable for single-instance services and deterministic {@link Clock} tests.
 */
public final class InMemoryLockManager implements LockManager {

  private final String ownerId;
  private final Clock clock;
  private final Duration retryInterval;
  private final boolean autoRenew;
  private final @Nullable Consumer<LockLease> onLeaseLost;
  private final ConcurrentHashMap<String, LockLease> leases = new ConcurrentHashMap<>();
  private final AtomicLong fencingSequence = new AtomicLong();
  private final AtomicLong acquireCounter = new AtomicLong();

  private InMemoryLockManager(Builder builder) {
    this.ownerId = builder.ownerId;
    this.clock = builder.clock;
    this.retryInterval = builder.retryInterval;
    this.autoRenew = builder.autoRenew;
    this.onLeaseLost = builder.onLeaseLost;
  }

  /** Creates a default {@link InMemoryLockManager}. */
  public static InMemoryLockManager create() {
    return builder().build();
  }

  /** Creates a new {@link InMemoryLockManager} builder. */
  public static Builder builder() {
    return new Builder();
  }

  @Override
  public Optional<LockLease> tryAcquire(String name, Duration lease) {
    String normalized = LockManagerSupport.requireLockName(name);
    Duration validLease = LockManagerSupport.requirePositiveDuration(lease, "lease");
    Instant now = clock.instant();
    if ((acquireCounter.incrementAndGet() & 0xFFL) == 0L) {
      leases.entrySet().removeIf(entry -> entry.getValue().isExpired(now));
    }
    Instant expiresAt = now.plus(validLease);
    AtomicReference<LockLease> acquiredRef = new AtomicReference<>();
    leases.compute(
        normalized,
        (key, existing) -> {
          if (existing != null && !existing.isExpired(now)) {
            return existing;
          }
          long token = fencingSequence.incrementAndGet();
          LockLease created = new LockLease(key, ownerId, token, expiresAt);
          acquiredRef.set(created);
          return created;
        });
    return Optional.ofNullable(acquiredRef.get());
  }

  @Override
  public LockLease acquire(String name, Duration lease, Duration waitTimeout) {
    return LockManagerSupport.acquireWithPolling(this, name, lease, waitTimeout, retryInterval);
  }

  @Override
  public boolean renew(LockLease lease, Duration extension) {
    Objects.requireNonNull(lease, "lease must not be null");
    Duration validExt = LockManagerSupport.requirePositiveDuration(extension, "extension");
    Instant now = clock.instant();
    AtomicReference<Boolean> renewed = new AtomicReference<>(Boolean.FALSE);
    leases.computeIfPresent(
        lease.name(),
        (key, existing) -> {
          if (!existing.ownerId().equals(lease.ownerId())
              || existing.fencingToken() != lease.fencingToken()
              || existing.isExpired(now)) {
            return existing;
          }
          renewed.set(Boolean.TRUE);
          return new LockLease(
              existing.name(), existing.ownerId(), existing.fencingToken(), now.plus(validExt));
        });
    return Boolean.TRUE.equals(renewed.get());
  }

  @Override
  public void release(LockLease lease) {
    Objects.requireNonNull(lease, "lease must not be null");
    leases.computeIfPresent(
        lease.name(),
        (key, existing) ->
            existing.ownerId().equals(lease.ownerId())
                    && existing.fencingToken() == lease.fencingToken()
                ? null
                : existing);
  }

  @Override
  public <T> T withLockLease(
      String name, Duration lease, Duration waitTimeout, Function<LockLease, T> work) {
    Objects.requireNonNull(work, "work must not be null");
    LockLease acquired = acquire(name, lease, waitTimeout);
    return LockManagerSupport.runWithOptionalAutoRenew(
        this, acquired, lease, autoRenew, onLeaseLost, work);
  }

  @Override
  public <T> Optional<T> tryWithLock(String name, Duration lease, Supplier<T> work) {
    Objects.requireNonNull(work, "work must not be null");
    Optional<LockLease> acquired = tryAcquire(name, lease);
    if (acquired.isEmpty()) {
      return Optional.empty();
    }
    return Optional.ofNullable(
        LockManagerSupport.runWithOptionalAutoRenew(
            this, acquired.get(), lease, autoRenew, onLeaseLost, ignored -> work.get()));
  }

  @Override
  public boolean tryWithLockVoid(String name, Duration lease, Runnable work) {
    Objects.requireNonNull(work, "work must not be null");
    Optional<LockLease> acquired = tryAcquire(name, lease);
    if (acquired.isEmpty()) {
      return false;
    }
    LockManagerSupport.runWithOptionalAutoRenew(
        this,
        acquired.get(),
        lease,
        autoRenew,
        onLeaseLost,
        ignored -> {
          work.run();
          return Boolean.TRUE;
        });
    return true;
  }

  @Override
  public long activeLockCount() {
    Instant now = clock.instant();
    return leases.values().stream().filter(l -> !l.isExpired(now)).count();
  }

  /** Fluent builder for {@link InMemoryLockManager}. */
  public static final class Builder {

    private String ownerId = UUID.randomUUID().toString();
    private Clock clock = Clock.systemUTC();
    private Duration retryInterval = Duration.ofMillis(25);
    private boolean autoRenew;
    private @Nullable Consumer<LockLease> onLeaseLost;

    private Builder() {}

    /** Sets the owner identifier attached to acquired leases. */
    public Builder ownerId(String ownerId) {
      this.ownerId = LockManagerSupport.requireOwnerId(ownerId);
      return this;
    }

    /** Sets the {@link Clock} used for lease expiration checks (primarily for testing). */
    public Builder clock(Clock clock) {
      this.clock = Objects.requireNonNull(clock, "clock must not be null");
      return this;
    }

    /** Sets the polling interval while waiting for a busy lock (default 25ms). */
    public Builder retryInterval(Duration retryInterval) {
      this.retryInterval =
          LockManagerSupport.requirePositiveDuration(retryInterval, "retryInterval");
      return this;
    }

    /** Enables background virtual-thread lease renewal during {@code withLock*} calls. */
    public Builder autoRenew(boolean autoRenew) {
      this.autoRenew = autoRenew;
      return this;
    }

    /** Registers a callback invoked if background auto-renewal detects a lost/expired lease. */
    public Builder onLeaseLost(Consumer<LockLease> onLeaseLost) {
      this.onLeaseLost = Objects.requireNonNull(onLeaseLost, "onLeaseLost must not be null");
      return this;
    }

    /** Builds the {@link InMemoryLockManager}. */
    public InMemoryLockManager build() {
      return new InMemoryLockManager(this);
    }
  }
}
