package io.kestrel.aot.jdbc;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a compile-time validated SQL {@code DELETE} statement on a {@link Repository} method.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface Delete {

  /**
   * Parameterized SQL {@code DELETE} statement using {@code :name} or {@code :param.component}
   * placeholders.
   *
   * @return SQL delete statement.
   */
  String value();
}
