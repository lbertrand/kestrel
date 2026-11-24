package io.kestrel.aot.jdbc;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Overrides the SQL column name used when generating a {@code *_RowMapper} for a {@link RowMapped}
 * record component. When omitted, the column name defaults to {@code snake_case}.
 */
@Target({ElementType.RECORD_COMPONENT, ElementType.PARAMETER})
@Retention(RetentionPolicy.SOURCE)
public @interface Column {

  /**
   * Explicit SQL column name or alias.
   *
   * @return Column name.
   */
  String value();
}
