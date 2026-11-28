package io.kestrel.jdbc;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * {@link QueryOperations} view pinned strictly to the primary writer pool of a {@link Database}.
 */
final class WriterQueryOperations implements QueryOperations {

  private final Database database;

  WriterQueryOperations(Database database) {
    this.database = database;
  }

  @Override
  public <T> List<T> query(String sql, RowMapper<T> mapper, Object... params) {
    return database.queryOnWriter(sql, mapper, params);
  }

  @Override
  public <T> Optional<T> queryOne(String sql, RowMapper<T> mapper, Object... params) {
    return database.queryOneOnWriter(sql, mapper, params);
  }

  @Override
  public int update(String sql, Object... params) {
    return database.update(sql, params);
  }

  @Override
  public OptionalLong insertAndReturnKey(String sql, Object... params) {
    return database.insertAndReturnKey(sql, params);
  }

  @Override
  public int[] batchUpdate(String sql, List<Object[]> batchParams) {
    return database.batchUpdate(sql, batchParams);
  }

  @Override
  public void execute(String sql) {
    database.execute(sql);
  }
}
