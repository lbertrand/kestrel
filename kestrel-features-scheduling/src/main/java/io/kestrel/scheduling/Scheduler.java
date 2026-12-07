package io.kestrel.scheduling;

import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.kestrel.LifecycleComponent;

import org.jspecify.annotations.Nullable;

/**
 * Virtual-thread-native background task scheduler implementing {@link LifecycleComponent} for
 * automatic startup and graceful shutdown draining with Kestrel.
 */
public final class Scheduler implements LifecycleComponent, AutoCloseable {

  private static final System.Logger LOGGER = System.getLogger(Scheduler.class.getName());
  private static final Duration DEFAULT_CLOSE_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration INTERRUPT_DRAIN_WAIT = Duration.ofMillis(500);

  private enum State {
    CREATED,
    RUNNING,
    STOPPED
  }

  private final List<ScheduledTaskState> tasks;
  private final Map<String, ScheduledTaskState> tasksByName;
  private final Clock clock;
  private final AtomicReference<State> state = new AtomicReference<>(State.CREATED);
  private final AtomicReference<@Nullable ScheduledExecutorService> timerRef =
      new AtomicReference<>();
  private final Set<Thread> activeThreads = ConcurrentHashMap.newKeySet();
  private final ReentrantLock drainLock = new ReentrantLock();
  private final Condition drainedCondition = drainLock.newCondition();
  private final AtomicLong executionSequence = new AtomicLong();

  private Scheduler(List<TaskConfigurator.TaskSpec> specs, Clock clock) {
    this.clock = clock;
    List<ScheduledTaskState> list = new ArrayList<>(specs.size());
    Map<String, ScheduledTaskState> byName = new LinkedHashMap<>();
    for (TaskConfigurator.TaskSpec spec : specs) {
      ScheduledTaskState taskState = new ScheduledTaskState(spec, clock);
      list.add(taskState);
      byName.put(spec.name(), taskState);
    }
    this.tasks = List.copyOf(list);
    this.tasksByName = Map.copyOf(byName);
  }

  /**
   * Creates a new {@link Scheduler} builder.
   *
   * @return New {@link Builder}.
   */
  public static Builder builder() {
    return new Builder();
  }

  @Override
  public void start() {
    State current = state.get();
    if (current == State.STOPPED) {
      throw new IllegalStateException("Scheduler has already been stopped and cannot restart");
    }
    if (!state.compareAndSet(State.CREATED, State.RUNNING)) {
      return;
    }
    ScheduledExecutorService timer =
        Executors.newSingleThreadScheduledExecutor(
            runnable ->
                Thread.ofPlatform()
                    .daemon(true)
                    .name("kestrel-scheduler-timer")
                    .unstarted(runnable));
    timerRef.set(timer);
    try {
      for (ScheduledTaskState taskState : tasks) {
        scheduleTask(timer, taskState);
      }
    } catch (Throwable failure) {
      for (ScheduledTaskState taskState : tasks) {
        taskState.cancelScheduledFuture();
      }
      timerRef.compareAndSet(timer, null);
      timer.shutdownNow();
      state.set(State.STOPPED);
      throw failure;
    }
    if (!isRunning()) {
      timerRef.compareAndSet(timer, null);
      timer.shutdownNow();
      return;
    }
    LOGGER.log(
        System.Logger.Level.INFO, "Kestrel Scheduler started with {0} task(s)", tasks.size());
  }

  @Override
  public void stop(Duration timeout) {
    Objects.requireNonNull(timeout, "timeout must not be null");
    State prev;
    drainLock.lock();
    try {
      prev = state.getAndSet(State.STOPPED);
    } finally {
      drainLock.unlock();
    }
    if (prev == State.STOPPED) {
      return;
    }
    for (ScheduledTaskState taskState : tasks) {
      taskState.cancelScheduledFuture();
    }
    ScheduledExecutorService timer = timerRef.getAndSet(null);
    if (timer != null) {
      timer.shutdownNow();
    }
    boolean drained = awaitActiveThreads(timeout);
    if (!drained) {
      for (Thread thread : activeThreads) {
        thread.interrupt();
      }
      awaitActiveThreads(INTERRUPT_DRAIN_WAIT);
    }
    LOGGER.log(System.Logger.Level.INFO, "Kestrel Scheduler stopped");
  }

  @Override
  public void close() {
    stop(DEFAULT_CLOSE_TIMEOUT);
  }

  /**
   * Returns whether this scheduler is currently running.
   *
   * @return {@code true} when started and not yet stopped.
   */
  public boolean isRunning() {
    return state.get() == State.RUNNING;
  }

  /**
   * Returns whether this scheduler has been stopped or closed.
   *
   * @return {@code true} after {@link #stop(Duration)} or {@link #close()}.
   */
  public boolean isClosed() {
    return state.get() == State.STOPPED;
  }

  /**
   * Returns an immutable snapshot of execution statistics for all registered tasks.
   *
   * @return Immutable list of {@link TaskStats}.
   */
  public List<TaskStats> snapshot() {
    return tasks.stream().map(ScheduledTaskState::snapshot).toList();
  }

  /**
   * Returns the current execution statistics for the named task.
   *
   * @param name Registered task name.
   * @return Optional {@link TaskStats}.
   */
  public Optional<TaskStats> stats(String name) {
    Objects.requireNonNull(name, "name must not be null");
    ScheduledTaskState taskState = tasksByName.get(name);
    return taskState != null ? Optional.of(taskState.snapshot()) : Optional.empty();
  }

  /**
   * Immediately executes the named task on a dedicated virtual thread and waits for completion.
   *
   * @param name Registered task name.
   */
  public void triggerNow(String name) {
    Objects.requireNonNull(name, "name must not be null");
    if (isClosed()) {
      throw new IllegalStateException("Scheduler is closed");
    }
    ScheduledTaskState taskState = tasksByName.get(name);
    if (taskState == null) {
      throw new IllegalArgumentException("Unknown scheduled task: " + name);
    }
    taskState.forceAcquireRunPermit();
    CountDownLatch done = new CountDownLatch(1);
    if (!dispatchVirtualThread(taskState, done::countDown)) {
      throw new IllegalStateException("Scheduler is closed");
    }
    try {
      done.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("Interrupted while waiting for task '" + name + "'", e);
    }
  }

  private void scheduleTask(ScheduledExecutorService timer, ScheduledTaskState taskState) {
    TaskConfigurator.TaskSpec spec = taskState.spec();
    if (spec.triggerKind() == TaskConfigurator.TriggerKind.FIXED_RATE) {
      scheduleSafely(
          taskState,
          () ->
              timer.scheduleAtFixedRate(
                  () -> dispatchIfPermitted(taskState),
                  spec.initialDelay().toMillis(),
                  Objects.requireNonNull(spec.interval()).toMillis(),
                  TimeUnit.MILLISECONDS));
    } else if (spec.triggerKind() == TaskConfigurator.TriggerKind.FIXED_DELAY) {
      scheduleNextFixedDelay(timer, taskState, spec.initialDelay());
    } else {
      scheduleNextCron(timer, taskState, null);
    }
  }

  private void dispatchIfPermitted(ScheduledTaskState taskState) {
    if (!isRunning()) {
      return;
    }
    if (!taskState.tryAcquireRunPermit()) {
      return;
    }
    dispatchVirtualThread(taskState, null);
  }

  private void scheduleNextFixedDelay(
      ScheduledExecutorService timer, ScheduledTaskState taskState, Duration delay) {
    if (!isRunning()) {
      return;
    }
    long delayMillis = Math.max(1L, delay.toMillis());
    scheduleSafely(
        taskState,
        () ->
            timer.schedule(
                () -> {
                  if (!isRunning()) {
                    return;
                  }
                  Duration interval = Objects.requireNonNull(taskState.spec().interval());
                  if (!taskState.tryAcquireRunPermit()) {
                    scheduleNextFixedDelay(timer, taskState, interval);
                    return;
                  }
                  dispatchVirtualThread(
                      taskState, () -> scheduleNextFixedDelay(timer, taskState, interval));
                },
                delayMillis,
                TimeUnit.MILLISECONDS));
  }

  private void scheduleNextCron(
      ScheduledExecutorService timer,
      ScheduledTaskState taskState,
      @Nullable ZonedDateTime previousTarget) {
    if (!isRunning()) {
      return;
    }
    TaskConfigurator.TaskSpec spec = taskState.spec();
    CronExpression cron = Objects.requireNonNull(spec.cron());
    ZonedDateTime now = ZonedDateTime.ofInstant(clock.instant(), spec.zone());
    ZonedDateTime reference =
        previousTarget != null && previousTarget.isAfter(now) ? previousTarget : now;
    ZonedDateTime next = cron.nextAfter(reference);
    long delayMillis = Math.max(1L, Duration.between(now, next).toMillis());
    scheduleSafely(
        taskState,
        () ->
            timer.schedule(
                () -> {
                  if (!isRunning()) {
                    return;
                  }
                  dispatchIfPermitted(taskState);
                  scheduleNextCron(timer, taskState, next);
                },
                delayMillis,
                TimeUnit.MILLISECONDS));
  }

  private void scheduleSafely(
      ScheduledTaskState taskState, Supplier<ScheduledFuture<?>> scheduleCall) {
    if (!isRunning()) {
      return;
    }
    try {
      ScheduledFuture<?> future = scheduleCall.get();
      taskState.setScheduledFuture(future);
      if (!isRunning()) {
        taskState.cancelScheduledFuture();
      }
    } catch (RejectedExecutionException rejected) {
      if (isRunning()) {
        throw rejected;
      }
    }
  }

  private boolean dispatchVirtualThread(
      ScheduledTaskState taskState, @Nullable Runnable afterExecution) {
    long seq = executionSequence.incrementAndGet();
    Thread thread =
        Thread.ofVirtual()
            .name("kestrel-sched-" + taskState.spec().name() + "-", seq)
            .unstarted(
                () -> {
                  try {
                    taskState.executeWithTracking();
                  } finally {
                    activeThreads.remove(Thread.currentThread());
                    signalIfDrained();
                    if (afterExecution != null) {
                      afterExecution.run();
                    }
                  }
                });
    drainLock.lock();
    try {
      if (isClosed()) {
        taskState.releaseRunPermit();
        return false;
      }
      activeThreads.add(thread);
      try {
        thread.start();
      } catch (Throwable startFailure) {
        activeThreads.remove(thread);
        taskState.releaseRunPermit();
        signalIfDrained();
        throw startFailure;
      }
    } finally {
      drainLock.unlock();
    }
    return true;
  }

  private void signalIfDrained() {
    if (activeThreads.isEmpty()) {
      drainLock.lock();
      try {
        drainedCondition.signalAll();
      } finally {
        drainLock.unlock();
      }
    }
  }

  private boolean awaitActiveThreads(Duration timeout) {
    if (activeThreads.isEmpty()) {
      return true;
    }
    long deadlineNanos = System.nanoTime() + Math.max(0L, timeout.toNanos());
    drainLock.lock();
    try {
      while (!activeThreads.isEmpty()) {
        long remaining = deadlineNanos - System.nanoTime();
        if (remaining <= 0L) {
          return false;
        }
        if (!drainedCondition.await(remaining, TimeUnit.NANOSECONDS) && !activeThreads.isEmpty()) {
          return false;
        }
      }
      return true;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    } finally {
      drainLock.unlock();
    }
  }

  /** Fluent builder for {@link Scheduler}. */
  public static final class Builder {

    private final Map<String, TaskConfigurator.TaskSpec> specs = new LinkedHashMap<>();
    private Clock clock = Clock.systemUTC();

    private Builder() {}

    /**
     * Registers a fixed-rate task.
     *
     * @param name Unique task name.
     * @param interval Positive execution interval.
     * @param action Task body.
     * @return This builder for chaining.
     */
    public Builder every(String name, Duration interval, Runnable action) {
      return task(name, cfg -> cfg.every(interval).run(action));
    }

    /**
     * Registers a fixed-delay task.
     *
     * @param name Unique task name.
     * @param delay Positive delay after completion.
     * @param action Task body.
     * @return This builder for chaining.
     */
    public Builder fixedDelay(String name, Duration delay, Runnable action) {
      return task(name, cfg -> cfg.fixedDelay(delay).run(action));
    }

    /**
     * Registers a 5-field cron task evaluated in UTC.
     *
     * @param name Unique task name.
     * @param expression 5-field cron expression.
     * @param action Task body.
     * @return This builder for chaining.
     */
    public Builder cron(String name, String expression, Runnable action) {
      return cron(name, expression, ZoneOffset.UTC, action);
    }

    /**
     * Registers a 5-field cron task evaluated in {@code zone}.
     *
     * @param name Unique task name.
     * @param expression 5-field cron expression.
     * @param zone Time zone for cron evaluation.
     * @param action Task body.
     * @return This builder for chaining.
     */
    public Builder cron(String name, String expression, ZoneId zone, Runnable action) {
      return task(name, cfg -> cfg.cron(expression, zone).run(action));
    }

    /**
     * Registers a fully customized task.
     *
     * @param name Unique task name.
     * @param configurer Configuration callback.
     * @return This builder for chaining.
     */
    public Builder task(String name, Consumer<TaskConfigurator> configurer) {
      Objects.requireNonNull(name, "name must not be null");
      Objects.requireNonNull(configurer, "configurer must not be null");
      String trimmed = name.trim();
      if (trimmed.isEmpty()) {
        throw new IllegalArgumentException("Task name must not be blank");
      }
      if (specs.containsKey(trimmed)) {
        throw new IllegalArgumentException("Duplicate scheduled task name: " + trimmed);
      }
      TaskConfigurator cfg = new TaskConfigurator(trimmed);
      configurer.accept(cfg);
      specs.put(trimmed, cfg.buildSpec());
      return this;
    }

    /**
     * Overrides the {@link Clock} used for timestamps and cron delay calculation (for testing).
     *
     * @param clock Clock instance.
     * @return This builder for chaining.
     */
    public Builder clock(Clock clock) {
      this.clock = Objects.requireNonNull(clock, "clock must not be null");
      return this;
    }

    /**
     * Builds an immutable {@link Scheduler} instance.
     *
     * @return New {@link Scheduler}.
     */
    public Scheduler build() {
      return new Scheduler(List.copyOf(specs.values()), clock);
    }
  }
}
