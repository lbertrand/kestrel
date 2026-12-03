package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a {@code @Get} {@code void} route handler method as a Server-Sent Events ({@code
 * text/event-stream}) stream, injecting an {@code io.kestrel.http.SseEmitter} parameter.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface Sse {}
