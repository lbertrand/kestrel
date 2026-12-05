package io.kestrel.aot.outbox;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Configures a compile-time transactional outbox relay and {@code Outbox} bean on a
 * {@code @Kestrel} or {@code @Factory} class.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.CLASS)
@Documented
public @interface OutboxRelay {

  /** Fixed-delay polling interval as an ISO-8601 duration (default {@code "PT1S"}). */
  String pollInterval() default "PT1S";

  /** Maximum number of events claimed per poll batch (default {@code 50}). */
  int batchSize() default 50;

  /**
   * Maximum delivery attempts before moving an event to {@code DEAD_LETTER} (default {@code 10}).
   */
  int maxAttempts() default 10;

  /** Outbox SQL table name (default {@code "kestrel_outbox"}). */
  String tableName() default "kestrel_outbox";
}
