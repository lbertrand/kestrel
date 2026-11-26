package io.kestrel.aot.mapping;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Container annotation for repeatable {@link Mapping} declarations. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface Mappings {

  /** Declared component mappings. */
  Mapping[] value();
}
