package io.kestrel.aot.messaging;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method on a {@code @Singleton} or {@code @Kestrel} bean as a broker message listener.
 *
 * <p>Accepted parameter types are {@code Message}, {@code String}, {@code byte[]}, or a
 * {@code @Json}-annotated record/class decoded via hoisted zero-reflection {@code JsonCodec<T>}.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.CLASS)
public @interface MessageListener {

  /** Topic name to subscribe to (must not be blank). */
  String topic();

  /** Optional consumer group identifier (defaults to {@code MessagingConfig.defaultGroupId()}). */
  String groupId() default "";

  /** Number of virtual-thread consumer loops for this subscription (must be {@code >= 1}). */
  int concurrency() default 1;
}
