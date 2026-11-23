package io.kestrel.aot.validation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Requires the annotated string, collection, map, or array size to be within {@code [min, max]}.
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface Size {

  /** Minimum allowed size (inclusive). */
  int min() default 0;

  /** Maximum allowed size (inclusive). */
  int max() default Integer.MAX_VALUE;

  /** Optional custom failure message. */
  String message() default "";
}
