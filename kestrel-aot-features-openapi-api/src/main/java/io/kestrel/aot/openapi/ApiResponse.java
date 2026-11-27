package io.kestrel.aot.openapi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Documents an additional or customized HTTP response status code on a route handler method. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
@Repeatable(ApiResponses.class)
public @interface ApiResponse {
  int status();

  String description() default "";
}
