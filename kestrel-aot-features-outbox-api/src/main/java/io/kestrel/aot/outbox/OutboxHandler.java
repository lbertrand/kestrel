package io.kestrel.aot.outbox;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method on a {@code @Singleton} bean as a compile-time handler for a specific outbox
 * {@link #eventType()}.
 *
 * <p>The annotated method must accept a single parameter of either {@code
 * io.kestrel.outbox.OutboxEvent} or a {@code @Json}-annotated record/class deserialized via {@code
 * JsonCodec}.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.CLASS)
@Documented
public @interface OutboxHandler {

  /** Logical event type handled by this method (must be non-blank and unique). */
  String eventType();
}
