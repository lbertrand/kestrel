package io.kestrel.aot.jdbc;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an interface for compile-time generation of a zero-reflection {@code *_Impl} JDBC
 * repository {@code @Singleton} bean backed by {@code io.kestrel.jdbc.Database}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface Repository {

  /**
   * Optional {@code @Named} qualifier selecting which {@code Database} bean backs this repository
   * in multi-database applications.
   *
   * @return Qualifier name, or empty for the default unqualified {@code Database} bean.
   */
  String database() default "";
}
