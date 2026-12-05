package io.kestrel.aot.websocket;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks a method on a {@link WebSocket} endpoint invoked when an uncaught session error occurs. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface OnError {}
