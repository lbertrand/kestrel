package io.kestrel.aot.httpclient;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Configures a compile-time-validated request timeout (ISO-8601 duration, e.g. {@code "PT2S"}) on
 * an {@code @HttpClient} interface or method.
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface Timeout {

  /** Strictly positive ISO-8601 duration (for example {@code "PT2S"}). */
  String value();
}
