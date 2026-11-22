package io.kestrel.aot.config;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares an external, classpath, or remote configuration source to wire directly into a
 * {@code @Kestrel} AOT application via {@code DynamicConfig.builder()}.
 */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
@Repeatable(ConfigSources.class)
public @interface ConfigSource {

  /**
   * Filesystem configuration file path (YAML or {@code .properties}).
   *
   * @return The file path, or empty if another source kind is used.
   */
  String file() default "";

  /**
   * Filesystem directory path (e.g., mounted Kubernetes ConfigMaps or Secrets).
   *
   * @return The directory path, or empty if another source kind is used.
   */
  String directory() default "";

  /**
   * Classpath configuration resource name (YAML or {@code .properties}).
   *
   * @return The classpath resource name, or empty if another source kind is used.
   */
  String classpath() default "";

  /**
   * URL configuration source location (e.g., {@code https://...} or {@code file:///...}).
   *
   * @return The configuration URL, or empty if another source kind is used.
   */
  String url() default "";

  /**
   * Whether a missing source should be ignored instead of failing startup.
   *
   * @return {@code true} if the source is optional.
   */
  boolean optional() default false;

  /**
   * Polling interval for periodic source reloads (ISO-8601 duration or shorthand such as {@code 5s}
   * / {@code 250ms}). Not supported with {@link #classpath()} or {@link #watch()}.
   *
   * @return The polling interval string, or empty to disable polling.
   */
  String pollInterval() default "";

  /**
   * Enables OS filesystem watching for {@link #file()} and {@link #directory()} sources. Not
   * supported with {@link #classpath()}, {@link #url()}, or {@link #pollInterval()}.
   *
   * @return {@code true} to enable filesystem watching.
   */
  boolean watch() default false;
}
