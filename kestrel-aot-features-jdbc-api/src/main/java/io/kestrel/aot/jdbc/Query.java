package io.kestrel.aot.jdbc;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Declares a compile-time validated SQL {@code SELECT} query on a {@link Repository} method. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface Query {

  /**
   * Parameterized SQL {@code SELECT} query using {@code :name} or {@code :param.component}
   * placeholders.
   *
   * @return SQL query string.
   */
  String value();
}
