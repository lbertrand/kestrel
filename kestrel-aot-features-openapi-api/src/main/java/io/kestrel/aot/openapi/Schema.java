package io.kestrel.aot.openapi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Attaches OpenAPI schema metadata to a DTO type, record component, field, or route parameter. */
@Target({ElementType.RECORD_COMPONENT, ElementType.FIELD, ElementType.PARAMETER, ElementType.TYPE})
@Retention(RetentionPolicy.SOURCE)
public @interface Schema {
  String description() default "";

  String example() default "";

  String format() default "";

  boolean hidden() default false;
}
