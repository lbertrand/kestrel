package io.kestrel.jdbc;

/**
 * Functional zero-reflection mapper converting a JDBC {@link Row} into a domain object.
 *
 * @param <T> Target mapped type.
 */
@FunctionalInterface
public interface RowMapper<T> {

  /**
   * Maps the current {@link Row} into an instance of {@code T}.
   *
   * @param row Current result row.
   * @return Mapped instance.
   */
  T map(Row row);
}
