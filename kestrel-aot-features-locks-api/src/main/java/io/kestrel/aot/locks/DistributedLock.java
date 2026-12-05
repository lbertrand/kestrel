package io.kestrel.aot.locks;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Guards a {@code @Singleton} or {@code @Scheduled} method with a distributed lease lock resolved
 * at compile time via {@code LockManager}.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.CLASS)
@Documented
public @interface DistributedLock {

  /** Logical lock name (must be non-blank). */
  String name();

  /** Lease duration as a positive ISO-8601 duration (default {@code "PT30S"}). */
  String lease() default "PT30S";

  /** Maximum wait timeout as a non-negative ISO-8601 duration (default {@code "PT0S"}). */
  String waitTimeout() default "PT0S";

  /** Policy when the lock cannot be acquired (default {@link BusyPolicy#SKIP}). */
  BusyPolicy onBusy() default BusyPolicy.SKIP;
}
