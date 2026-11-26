package io.kestrel.jdbc;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

final class JdbcSupport {

  private JdbcSupport() {}

  static <T> List<T> query(
      Connection connection, String sql, RowMapper<T> mapper, Object... params) {
    Objects.requireNonNull(sql, "sql must not be null");
    Objects.requireNonNull(mapper, "mapper must not be null");
    try (PreparedStatement stmt = connection.prepareStatement(sql)) {
      bindParams(stmt, params);
      try (ResultSet rs = stmt.executeQuery()) {
        Row row = new ResultSetRow(rs);
        List<T> results = new ArrayList<>();
        while (rs.next()) {
          results.add(mapper.map(row));
        }
        return results.isEmpty() ? List.of() : Collections.unmodifiableList(results);
      }
    } catch (SQLException e) {
      throw new DatabaseException("Query failed: " + e.getMessage(), e);
    }
  }

  static <T> Optional<T> queryOne(
      Connection connection, String sql, RowMapper<T> mapper, Object... params) {
    Objects.requireNonNull(sql, "sql must not be null");
    Objects.requireNonNull(mapper, "mapper must not be null");
    try (PreparedStatement stmt = connection.prepareStatement(sql)) {
      bindParams(stmt, params);
      try (ResultSet rs = stmt.executeQuery()) {
        if (!rs.next()) {
          return Optional.empty();
        }
        T first = mapper.map(new ResultSetRow(rs));
        if (rs.next()) {
          throw new DatabaseException("Expected at most one row, but query returned multiple rows");
        }
        return Optional.ofNullable(first);
      }
    } catch (SQLException e) {
      throw new DatabaseException("Query failed: " + e.getMessage(), e);
    }
  }

  static int update(Connection connection, String sql, Object... params) {
    Objects.requireNonNull(sql, "sql must not be null");
    try (PreparedStatement stmt = connection.prepareStatement(sql)) {
      bindParams(stmt, params);
      return stmt.executeUpdate();
    } catch (SQLException e) {
      throw new DatabaseException("Update failed: " + e.getMessage(), e);
    }
  }

  static OptionalLong insertAndReturnKey(Connection connection, String sql, Object... params) {
    Objects.requireNonNull(sql, "sql must not be null");
    try (PreparedStatement stmt =
        connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
      bindParams(stmt, params);
      stmt.executeUpdate();
      try (ResultSet keys = stmt.getGeneratedKeys()) {
        if (keys.next()) {
          return OptionalLong.of(keys.getLong(1));
        }
        return OptionalLong.empty();
      }
    } catch (SQLException e) {
      throw new DatabaseException("Insert failed: " + e.getMessage(), e);
    }
  }

  static int[] batchUpdate(Connection connection, String sql, List<Object[]> batchParams) {
    Objects.requireNonNull(sql, "sql must not be null");
    Objects.requireNonNull(batchParams, "batchParams must not be null");
    if (batchParams.isEmpty()) {
      return new int[0];
    }
    try (PreparedStatement stmt = connection.prepareStatement(sql)) {
      for (Object[] params : batchParams) {
        bindParams(stmt, params);
        stmt.addBatch();
      }
      return stmt.executeBatch();
    } catch (SQLException e) {
      throw new DatabaseException("Batch update failed: " + e.getMessage(), e);
    }
  }

  static void execute(Connection connection, String sql) {
    Objects.requireNonNull(sql, "sql must not be null");
    try (Statement stmt = connection.createStatement()) {
      stmt.execute(sql);
    } catch (SQLException e) {
      throw new DatabaseException("Execute failed: " + e.getMessage(), e);
    }
  }

  static void bindParams(PreparedStatement stmt, Object... params) throws SQLException {
    if (params == null) {
      return;
    }
    for (int i = 0; i < params.length; i++) {
      bindParam(stmt, i + 1, params[i]);
    }
  }

  private static void bindParam(PreparedStatement stmt, int index, Object value)
      throws SQLException {
    switch (value) {
      case null -> stmt.setObject(index, null);
      case String s -> stmt.setString(index, s);
      case Integer n -> stmt.setInt(index, n);
      case Long l -> stmt.setLong(index, l);
      case Double d -> stmt.setDouble(index, d);
      case Float f -> stmt.setFloat(index, f);
      case Short s -> stmt.setShort(index, s);
      case Boolean b -> stmt.setBoolean(index, b);
      default -> bindExtendedParam(stmt, index, value);
    }
  }

  private static void bindExtendedParam(PreparedStatement stmt, int index, Object value)
      throws SQLException {
    switch (value) {
      case Instant inst -> stmt.setTimestamp(index, Timestamp.from(inst));
      case LocalDate date -> stmt.setDate(index, Date.valueOf(date));
      case LocalDateTime dt -> stmt.setTimestamp(index, Timestamp.valueOf(dt));
      case Enum<?> e -> stmt.setString(index, e.name());
      default -> stmt.setObject(index, value);
    }
  }
}
