package io.kestrel.aot.validation;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Requires the annotated {@link String} to be non-null and contain non-whitespace characters. */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER})
public @interface NotBlank {

  /** Validation failure message. */
  String message() default "must not be blank";
}
