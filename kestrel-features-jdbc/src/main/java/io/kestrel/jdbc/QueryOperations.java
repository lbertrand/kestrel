package io.kestrel.jdbc;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/** Common JDBC query and update operations shared by {@link Database} and {@link Transaction}. */
public interface QueryOperations {

  /**
   * Executes a SQL query and maps every row using {@code mapper}.
   *
   * @param sql Parameterized SQL query.
   * @param mapper Zero-reflection row mapper.
   * @param params Positional bind parameters.
   * @param <T> Result element type.
   * @return List of mapped rows.
   */
  <T> List<T> query(String sql, RowMapper<T> mapper, Object... params);

  /**
   * Executes a SQL query expected to return zero or one row.
   *
   * @param sql Parameterized SQL query.
   * @param mapper Zero-reflection row mapper.
   * @param params Positional bind parameters.
   * @param <T> Result element type.
   * @return Optional mapped row, or {@link Optional#empty()} if no rows match.
   * @throws DatabaseException if more than one row is returned.
   */
  <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... params);

  /**
   * Executes a parameterized {@code INSERT}, {@code UPDATE}, or {@code DELETE} statement.
   *
   * @param sql Parameterized SQL DML statement.
   * @param params Positional bind parameters.
   * @return Number of affected rows.
   */
  int update(String sql, Object... params);

  /**
   * Executes an {@code INSERT} statement and returns the generated numeric primary key if present.
   *
   * @param sql Parameterized SQL {@code INSERT} statement.
   * @param params Positional bind parameters.
   * @return Generated key, or {@link OptionalLong#empty()} if the driver returned none.
   */
  OptionalLong insertAndReturnKey(String sql, Object... params);

  /**
   * Executes a batch of parameterized DML updates.
   *
   * @param sql Parameterized SQL DML statement.
   * @param batchParams Parameter arrays for each batch item.
   * @return Update counts for each batch entry.
   */
  int[] batchUpdate(String sql, List<Object[]> batchParams);

  /**
   * Executes a static DDL or administrative SQL statement.
   *
   * @param sql SQL statement to execute.
   */
  void execute(String sql);
}
