package io.kestrel.aot.cache;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Container annotation for repeatable {@link CacheSpec} declarations. */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface CacheSpecs {

  /**
   * Declared cache specifications.
   *
   * @return Array of {@link CacheSpec} declarations.
   */
  CacheSpec[] value();
}
