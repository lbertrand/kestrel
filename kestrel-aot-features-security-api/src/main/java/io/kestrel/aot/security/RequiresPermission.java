package io.kestrel.aot.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Requires the authenticated caller to hold all ({@link Match#ALL}, default) or at least one
 * ({@link Match#ANY}) of the specified fine-grained permissions (wildcard-aware).
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.SOURCE)
public @interface RequiresPermission {

  /** Required permission strings. */
  String[] value();

  /** Combination mode for multiple permissions (defaults to {@link Match#ALL}). */
  Match match() default Match.ALL;
}
