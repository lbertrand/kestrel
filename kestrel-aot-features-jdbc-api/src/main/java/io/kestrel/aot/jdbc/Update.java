package io.kestrel.aot.jdbc;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a compile-time validated SQL {@code UPDATE} statement on a {@link Repository} method.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
public @interface Update {

  /**
   * Parameterized SQL {@code UPDATE} statement using {@code :name} or {@code :param.component}
   * placeholders.
   *
   * @return SQL update statement.
   */
  String value();
}
