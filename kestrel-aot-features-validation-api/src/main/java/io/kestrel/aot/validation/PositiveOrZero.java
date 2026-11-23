package io.kestrel.aot.validation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Requires the annotated numeric value to be greater than or equal to {@code 0}. */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface PositiveOrZero {

  /** Validation failure message. */
  String message() default "must be greater than or equal to 0";
}
