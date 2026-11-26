package io.kestrel.aot.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Requires the authenticated caller to hold at least one ({@link Match#ANY}, default) or all
 * ({@link Match#ALL}) of the specified RBAC roles.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.SOURCE)
public @interface RolesAllowed {

  /** Required role names. */
  String[] value();

  /** Combination mode for multiple roles (defaults to {@link Match#ANY}). */
  Match match() default Match.ANY;
}
