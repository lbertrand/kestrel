package io.kestrel.aot.openapi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Customizes OpenAPI metadata for an annotated controller route handler method. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface Operation {
  String summary() default "";

  String description() default "";

  String operationId() default "";

  String[] tags() default {};

  boolean deprecated() default false;

  boolean hidden() default false;
}
