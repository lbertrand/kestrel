package io.kestrel.aot.openapi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Container annotation for repeatable {@link ApiResponse} declarations. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface ApiResponses {
  ApiResponse[] value();
}
