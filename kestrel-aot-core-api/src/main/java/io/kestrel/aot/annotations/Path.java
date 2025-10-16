package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks a class as a source of routes and defines a base path for all routes within it. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface Path {
  String value() default "";
}
