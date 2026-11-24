package io.kestrel.jdbc;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

final class ResultSetRow implements Row {

  private final ResultSet resultSet;

  ResultSetRow(ResultSet resultSet) {
    this.resultSet = resultSet;
  }

  @Override
  public @Nullable String getString(String column) {
    try {
      return resultSet.getString(column);
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public int getInt(String column) {
    try {
      return resultSet.getInt(column);
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public @Nullable Integer getNullableInt(String column) {
    try {
      int value = resultSet.getInt(column);
      return resultSet.wasNull() ? null : value;
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public long getLong(String column) {
    try {
      return resultSet.getLong(column);
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public @Nullable Long getNullableLong(String column) {
    try {
      long value = resultSet.getLong(column);
      return resultSet.wasNull() ? null : value;
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public double getDouble(String column) {
    try {
      return resultSet.getDouble(column);
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public @Nullable Double getNullableDouble(String column) {
    try {
      double value = resultSet.getDouble(column);
      return resultSet.wasNull() ? null : value;
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public float getFloat(String column) {
    try {
      return resultSet.getFloat(column);
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public @Nullable Float getNullableFloat(String column) {
    try {
      float value = resultSet.getFloat(column);
      return resultSet.wasNull() ? null : value;
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public short getShort(String column) {
    try {
      return resultSet.getShort(column);
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public @Nullable Short getNullableShort(String column) {
    try {
      short value = resultSet.getShort(column);
      return resultSet.wasNull() ? null : value;
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public boolean getBoolean(String column) {
    try {
      return resultSet.getBoolean(column);
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public @Nullable Boolean getNullableBoolean(String column) {
    try {
      boolean value = resultSet.getBoolean(column);
      return resultSet.wasNull() ? null : value;
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public @Nullable BigDecimal getBigDecimal(String column) {
    try {
      return resultSet.getBigDecimal(column);
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public @Nullable Instant getInstant(String column) {
    try {
      Timestamp timestamp = resultSet.getTimestamp(column);
      return timestamp != null ? timestamp.toInstant() : null;
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public @Nullable LocalDate getLocalDate(String column) {
    try {
      Date date = resultSet.getDate(column);
      return date != null ? date.toLocalDate() : null;
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public @Nullable LocalDateTime getLocalDateTime(String column) {
    try {
      Timestamp timestamp = resultSet.getTimestamp(column);
      return timestamp != null ? timestamp.toLocalDateTime() : null;
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public @Nullable UUID getUuid(String column) {
    try {
      Object raw = resultSet.getObject(column);
      if (raw == null) {
        return null;
      }
      if (raw instanceof UUID uuid) {
        return uuid;
      }
      if (raw instanceof String str) {
        return UUID.fromString(str);
      }
      throw new DatabaseException(
          "Unsupported UUID column value type for '" + column + "': " + raw.getClass().getName());
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public byte @Nullable [] getBytes(String column) {
    try {
      return resultSet.getBytes(column);
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  @Override
  public boolean isNull(String column) {
    try {
      resultSet.getObject(column);
      return resultSet.wasNull();
    } catch (SQLException e) {
      throw wrap(column, e);
    }
  }

  private static DatabaseException wrap(String column, SQLException e) {
    return new DatabaseException("Failed to read column '" + column + "': " + e.getMessage(), e);
  }
}
