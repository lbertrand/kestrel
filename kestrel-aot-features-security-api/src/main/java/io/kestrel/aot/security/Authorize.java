package io.kestrel.aot.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Delegates route authorization to a compile-time wired {@code @Singleton} {@code
 * io.kestrel.security.AuthorizationPolicy} bean.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.SOURCE)
public @interface Authorize {

  /** Concrete {@code AuthorizationPolicy} implementation class. */
  Class<?> value();
}
