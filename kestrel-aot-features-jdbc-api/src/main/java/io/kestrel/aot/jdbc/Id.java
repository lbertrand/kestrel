package io.kestrel.aot.jdbc;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks the primary-key component on a {@link Table}-annotated {@link RowMapped} record. */
@Target(ElementType.RECORD_COMPONENT)
@Retention(RetentionPolicy.SOURCE)
public @interface Id {

  /**
   * Whether the database generates the primary key on {@code INSERT}.
   *
   * @return {@code true} if the key is database-generated; {@code false} if caller-assigned.
   */
  boolean generated() default true;
}
