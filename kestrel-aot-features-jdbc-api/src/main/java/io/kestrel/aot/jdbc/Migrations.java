package io.kestrel.aot.jdbc;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Enables zero-reflection, compile-time discovered SQL schema migrations on a {@code @Kestrel}
 * application or {@code @Factory} database provider.
 *
 * <p>Migration files must reside under {@link #location()} and follow the naming convention {@code
 * V<version>__<description>.sql} (for example, {@code V1__create_notes.sql}).
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface Migrations {

  /**
   * Classpath resource directory containing {@code V<version>__<description>.sql} files, scanned at
   * compile time.
   *
   * @return Resource directory path.
   */
  String location() default "db/migrations";

  /**
   * Schema history table name used to track applied migrations.
   *
   * @return SQL table identifier.
   */
  String tableName() default "kestrel_schema_history";

  /**
   * Whether an empty history table should be baselined without executing SQL scripts.
   *
   * @return {@code true} to baseline when the history table is empty.
   */
  boolean baselineOnEmpty() default false;

  /**
   * Optional {@code @Named} qualifier selecting which {@code Database} bean to migrate.
   *
   * @return Qualifier name, or empty string for the default unqualified {@code Database} bean.
   */
  String database() default "";
}
