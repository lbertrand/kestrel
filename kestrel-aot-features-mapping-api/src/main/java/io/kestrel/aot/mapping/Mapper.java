package io.kestrel.aot.mapping;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an interface for compile-time generation of a zero-reflection {@code <Interface>_Impl}
 * {@code @Singleton} record mapper.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface Mapper {

  /** Optional collaborator mapper or helper classes injected via {@code @Inject} constructor. */
  Class<?>[] uses() default {};
}
