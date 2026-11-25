package io.kestrel.aot.jdbc;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import io.kestrel.aot.annotations.PersistenceMarker;

/**
 * Associates a {@link RowMapped} public {@code record} with a relational database table for
 * single-table AOT {@code CrudRepository} code generation.
 */
@PersistenceMarker
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface Table {

  /**
   * Database table name.
   *
   * @return Non-blank SQL table name.
   */
  String value();
}
