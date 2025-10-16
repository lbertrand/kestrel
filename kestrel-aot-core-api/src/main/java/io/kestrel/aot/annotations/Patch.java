package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks a method as a handler for HTTP PATCH requests. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.METHOD)
public @interface Patch {
  String value() default "";
}
