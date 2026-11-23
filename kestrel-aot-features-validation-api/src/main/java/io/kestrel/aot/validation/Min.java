package io.kestrel.aot.validation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Requires the annotated numeric value to be greater than or equal to {@link #value()}. */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface Min {

  /** Minimum allowed numeric value (inclusive). */
  long value();

  /** Optional custom failure message. */
  String message() default "";
}
