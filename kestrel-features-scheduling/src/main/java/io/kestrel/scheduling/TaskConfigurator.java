package io.kestrel.scheduling;

import java.time.Duration;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/** Fluent configurator for defining a single scheduled task on {@link Scheduler.Builder}. */
public final class TaskConfigurator {

  enum TriggerKind {
    FIXED_RATE,
    FIXED_DELAY,
    CRON
  }

  private final String name;
  private @Nullable TriggerKind triggerKind;
  private @Nullable Duration interval;
  private Duration initialDelay = Duration.ZERO;
  private @Nullable CronExpression cron;
  private ZoneId zone = ZoneOffset.UTC;
  private OverlapPolicy overlap = OverlapPolicy.SKIP_IF_RUNNING;
  private boolean overlapExplicitlySet;
  private @Nullable Runnable action;

  TaskConfigurator(String name) {
    this.name = name;
  }

  /**
   * Configures a fixed-rate schedule running at the specified interval.
   *
   * @param interval Positive interval between trigger attempts.
   * @return This configurator for chaining.
   */
  public TaskConfigurator every(Duration interval) {
    Objects.requireNonNull(interval, "interval must not be null");
    ensureNoTriggerYet();
    validatePositive(interval, "interval");
    this.triggerKind = TriggerKind.FIXED_RATE;
    this.interval = interval;
    return this;
  }

  /**
   * Configures a fixed-delay schedule waiting {@code delay} after each completed execution before
   * starting the next one.
   *
   * @param delay Positive delay between completion and the next execution.
   * @return This configurator for chaining.
   */
  public TaskConfigurator fixedDelay(Duration delay) {
    Objects.requireNonNull(delay, "delay must not be null");
    ensureNoTriggerYet();
    validatePositive(delay, "fixedDelay");
    this.triggerKind = TriggerKind.FIXED_DELAY;
    this.interval = delay;
    return this;
  }

  /**
   * Configures a 5-field cron schedule evaluated in UTC.
   *
   * @param expression Cron expression in {@code minute hour dom month dow} format.
   * @return This configurator for chaining.
   */
  public TaskConfigurator cron(String expression) {
    return cron(expression, ZoneOffset.UTC);
  }

  /**
   * Configures a 5-field cron schedule evaluated in {@code zone}.
   *
   * @param expression Cron expression in {@code minute hour dom month dow} format.
   * @param zone Time zone for evaluating cron fields.
   * @return This configurator for chaining.
   */
  public TaskConfigurator cron(String expression, ZoneId zone) {
    return cron(CronExpression.parse(expression), zone);
  }

  /**
   * Configures a pre-parsed {@link CronExpression} evaluated in {@code zone}.
   *
   * @param expression Parsed cron expression.
   * @param zone Time zone for evaluating cron fields.
   * @return This configurator for chaining.
   */
  public TaskConfigurator cron(CronExpression expression, ZoneId zone) {
    Objects.requireNonNull(expression, "expression must not be null");
    Objects.requireNonNull(zone, "zone must not be null");
    ensureNoTriggerYet();
    this.triggerKind = TriggerKind.CRON;
    this.cron = expression;
    this.zone = zone;
    return this;
  }

  /**
   * Sets an initial delay before the first fixed-rate or fixed-delay execution.
   *
   * @param initialDelay Non-negative delay before first run.
   * @return This configurator for chaining.
   */
  public TaskConfigurator initialDelay(Duration initialDelay) {
    Objects.requireNonNull(initialDelay, "initialDelay must not be null");
    if (initialDelay.isNegative()) {
      throw new IllegalArgumentException("initialDelay must not be negative: " + initialDelay);
    }
    this.initialDelay = initialDelay;
    return this;
  }

  /**
   * Sets the {@link OverlapPolicy} used when a trigger fires while a previous execution is active.
   *
   * @param overlap Overlap policy.
   * @return This configurator for chaining.
   */
  public TaskConfigurator overlap(OverlapPolicy overlap) {
    this.overlap = Objects.requireNonNull(overlap, "overlap must not be null");
    this.overlapExplicitlySet = true;
    return this;
  }

  /**
   * Sets the {@link Runnable} executed on each scheduled trigger.
   *
   * @param action Task body.
   * @return This configurator for chaining.
   */
  public TaskConfigurator run(Runnable action) {
    this.action = Objects.requireNonNull(action, "action must not be null");
    return this;
  }

  TaskSpec buildSpec() {
    if (triggerKind == null) {
      throw new IllegalStateException(
          "Scheduled task '" + name + "' must configure every(), fixedDelay(), or cron()");
    }
    if (action == null) {
      throw new IllegalStateException("Scheduled task '" + name + "' must configure run(...)");
    }
    if (triggerKind == TriggerKind.CRON && !initialDelay.isZero()) {
      throw new IllegalStateException(
          "Scheduled task '" + name + "' cannot combine cron() with non-zero initialDelay()");
    }
    if (triggerKind == TriggerKind.FIXED_DELAY
        && overlapExplicitlySet
        && overlap == OverlapPolicy.ALLOW_CONCURRENT) {
      throw new IllegalStateException(
          "Scheduled task '" + name + "' cannot combine fixedDelay() with ALLOW_CONCURRENT");
    }
    return new TaskSpec(name, triggerKind, interval, initialDelay, cron, zone, overlap, action);
  }

  private void ensureNoTriggerYet() {
    if (triggerKind != null) {
      throw new IllegalStateException(
          "Scheduled task '"
              + name
              + "' may only specify one trigger (every, fixedDelay, or cron)");
    }
  }

  private static void validatePositive(Duration duration, String label) {
    if (duration.isZero() || duration.isNegative() || duration.toMillis() < 1L) {
      throw new IllegalArgumentException(label + " must be >= 1ms: " + duration);
    }
  }

  record TaskSpec(
      String name,
      TriggerKind triggerKind,
      @Nullable Duration interval,
      Duration initialDelay,
      @Nullable CronExpression cron,
      ZoneId zone,
      OverlapPolicy overlap,
      Runnable action) {}
}
