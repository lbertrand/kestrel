package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Compile-time bean qualifier distinguishing multiple {@code @Singleton} or {@code @Bean} producers
 * of the same Java type with zero runtime reflection.
 */
@Retention(RetentionPolicy.CLASS)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.PARAMETER})
public @interface Named {

  /**
   * Unique non-blank qualifier name (for example {@code "primary"} or {@code "analytics"}).
   *
   * @return Qualifier name.
   */
  String value();
}
