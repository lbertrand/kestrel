package io.kestrel.aot.scheduling;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a background task method executed on virtual threads and wired at build time into the
 * application's {@code Scheduler}.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface Scheduled {

  /** Overlap policy applied when a scheduled trigger fires while a previous run is active. */
  enum Overlap {
    /** Skip the trigger if a previous execution is still active. */
    SKIP_IF_RUNNING,
    /** Allow concurrent executions on separate virtual threads. */
    ALLOW_CONCURRENT
  }

  /**
   * Fixed-rate ISO-8601 duration (for example {@code "PT30S"} or {@code "PT5M"}).
   *
   * @return ISO-8601 duration string, or empty if another trigger is used.
   */
  String every() default "";

  /**
   * Fixed-delay ISO-8601 duration between the end of one execution and the start of the next.
   *
   * @return ISO-8601 duration string, or empty if another trigger is used.
   */
  String fixedDelay() default "";

  /**
   * Initial ISO-8601 delay before the first fixed-rate or fixed-delay execution.
   *
   * @return ISO-8601 duration string, or empty for zero delay.
   */
  String initialDelay() default "";

  /**
   * Standard 5-field cron expression ({@code minute hour dom month dow}).
   *
   * @return Cron expression string, or empty if another trigger is used.
   */
  String cron() default "";

  /**
   * Time zone ID used to evaluate {@link #cron()} expressions.
   *
   * @return {@link java.time.ZoneId} identifier (defaults to {@code "UTC"}).
   */
  String zone() default "UTC";

  /**
   * Overlap policy when a trigger fires while a previous execution is still running.
   *
   * @return Overlap policy (defaults to {@link Overlap#SKIP_IF_RUNNING}).
   */
  Overlap overlap() default Overlap.SKIP_IF_RUNNING;

  /**
   * Optional unique task name (defaults to {@code ClassName.methodName}).
   *
   * @return Task name, or empty to use the default qualified method name.
   */
  String name() default "";
}
