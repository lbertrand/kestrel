package io.kestrel.aot.websocket;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a {@code @Singleton} class as a compile-time WebSocket endpoint mounted at {@link
 * #value()}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface WebSocket {

  /** Endpoint path template starting with {@code '/'} (for example {@code "/ws/chat/{room}"}). */
  String value();

  /** Maximum inbound message/frame size in bytes (default {@code 65536}). */
  int maxFrameBytes() default 65_536;

  /** ISO-8601 idle timeout duration (default {@code "PT5M"}). */
  String idleTimeout() default "PT5M";
}
