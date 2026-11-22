package io.kestrel.aot.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Container annotation for repeatable {@link ConfigSource} declarations. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface ConfigSources {

  /**
   * The declared configuration sources in priority order (highest first).
   *
   * @return The {@link ConfigSource} annotations.
   */
  ConfigSource[] value();
}
