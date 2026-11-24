package io.kestrel.jdbc;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/** Zero-reflection typed column reader facade over the current JDBC result row. */
public interface Row {

  /**
   * Reads a string column value.
   *
   * @param column Column name or label.
   * @return The column string value, or {@code null}.
   */
  @Nullable String getString(String column);

  /**
   * Reads a primitive {@code int} column value.
   *
   * @param column Column name or label.
   * @return The {@code int} value ({@code 0} if SQL NULL).
   */
  int getInt(String column);

  /**
   * Reads a nullable {@link Integer} column value.
   *
   * @param column Column name or label.
   * @return The {@link Integer} value, or {@code null} if SQL NULL.
   */
  @Nullable Integer getNullableInt(String column);

  /**
   * Reads a primitive {@code long} column value.
   *
   * @param column Column name or label.
   * @return The {@code long} value ({@code 0L} if SQL NULL).
   */
  long getLong(String column);

  /**
   * Reads a nullable {@link Long} column value.
   *
   * @param column Column name or label.
   * @return The {@link Long} value, or {@code null} if SQL NULL.
   */
  @Nullable Long getNullableLong(String column);

  /**
   * Reads a primitive {@code double} column value.
   *
   * @param column Column name or label.
   * @return The {@code double} value ({@code 0.0} if SQL NULL).
   */
  double getDouble(String column);

  /**
   * Reads a nullable {@link Double} column value.
   *
   * @param column Column name or label.
   * @return The {@link Double} value, or {@code null} if SQL NULL.
   */
  @Nullable Double getNullableDouble(String column);

  /**
   * Reads a primitive {@code float} column value.
   *
   * @param column Column name or label.
   * @return The {@code float} value ({@code 0.0f} if SQL NULL).
   */
  float getFloat(String column);

  /**
   * Reads a nullable {@link Float} column value.
   *
   * @param column Column name or label.
   * @return The {@link Float} value, or {@code null} if SQL NULL.
   */
  @Nullable Float getNullableFloat(String column);

  /**
   * Reads a primitive {@code short} column value.
   *
   * @param column Column name or label.
   * @return The {@code short} value ({@code 0} if SQL NULL).
   */
  short getShort(String column);

  /**
   * Reads a nullable {@link Short} column value.
   *
   * @param column Column name or label.
   * @return The {@link Short} value, or {@code null} if SQL NULL.
   */
  @Nullable Short getNullableShort(String column);

  /**
   * Reads a primitive {@code boolean} column value.
   *
   * @param column Column name or label.
   * @return The {@code boolean} value ({@code false} if SQL NULL).
   */
  boolean getBoolean(String column);

  /**
   * Reads a nullable {@link Boolean} column value.
   *
   * @param column Column name or label.
   * @return The {@link Boolean} value, or {@code null} if SQL NULL.
   */
  @Nullable Boolean getNullableBoolean(String column);

  /**
   * Reads a {@link BigDecimal} column value.
   *
   * @param column Column name or label.
   * @return The {@link BigDecimal} value, or {@code null}.
   */
  @Nullable BigDecimal getBigDecimal(String column);

  /**
   * Reads an {@link Instant} column value.
   *
   * @param column Column name or label.
   * @return The {@link Instant} value, or {@code null}.
   */
  @Nullable Instant getInstant(String column);

  /**
   * Reads a {@link LocalDate} column value.
   *
   * @param column Column name or label.
   * @return The {@link LocalDate} value, or {@code null}.
   */
  @Nullable LocalDate getLocalDate(String column);

  /**
   * Reads a {@link LocalDateTime} column value.
   *
   * @param column Column name or label.
   * @return The {@link LocalDateTime} value, or {@code null}.
   */
  @Nullable LocalDateTime getLocalDateTime(String column);

  /**
   * Reads a {@link UUID} column value.
   *
   * @param column Column name or label.
   * @return The {@link UUID} value, or {@code null}.
   */
  @Nullable UUID getUuid(String column);

  /**
   * Reads a binary {@code byte[]} column value.
   *
   * @param column Column name or label.
   * @return The {@code byte[]} value, or {@code null}.
   */
  byte @Nullable [] getBytes(String column);

  /**
   * Checks whether the given column value is SQL NULL.
   *
   * @param column Column name or label.
   * @return {@code true} if the column value is SQL NULL.
   */
  boolean isNull(String column);

  /**
   * Reads an optional string column value.
   *
   * @param column Column name or label.
   * @return Optional string value.
   */
  default Optional<String> getOptionalString(String column) {
    return Optional.ofNullable(getString(column));
  }

  /**
   * Reads an optional {@link Integer} column value.
   *
   * @param column Column name or label.
   * @return Optional integer value.
   */
  default Optional<Integer> getOptionalInt(String column) {
    return Optional.ofNullable(getNullableInt(column));
  }

  /**
   * Reads an optional {@link Long} column value.
   *
   * @param column Column name or label.
   * @return Optional long value.
   */
  default Optional<Long> getOptionalLong(String column) {
    return Optional.ofNullable(getNullableLong(column));
  }

  /**
   * Reads an optional {@link Double} column value.
   *
   * @param column Column name or label.
   * @return Optional double value.
   */
  default Optional<Double> getOptionalDouble(String column) {
    return Optional.ofNullable(getNullableDouble(column));
  }

  /**
   * Reads an optional {@link Float} column value.
   *
   * @param column Column name or label.
   * @return Optional float value.
   */
  default Optional<Float> getOptionalFloat(String column) {
    return Optional.ofNullable(getNullableFloat(column));
  }

  /**
   * Reads an optional {@link Short} column value.
   *
   * @param column Column name or label.
   * @return Optional short value.
   */
  default Optional<Short> getOptionalShort(String column) {
    return Optional.ofNullable(getNullableShort(column));
  }

  /**
   * Reads an optional {@link Boolean} column value.
   *
   * @param column Column name or label.
   * @return Optional boolean value.
   */
  default Optional<Boolean> getOptionalBoolean(String column) {
    return Optional.ofNullable(getNullableBoolean(column));
  }

  /**
   * Reads an optional {@link BigDecimal} column value.
   *
   * @param column Column name or label.
   * @return Optional decimal value.
   */
  default Optional<BigDecimal> getOptionalBigDecimal(String column) {
    return Optional.ofNullable(getBigDecimal(column));
  }

  /**
   * Reads an optional {@link Instant} column value.
   *
   * @param column Column name or label.
   * @return Optional instant value.
   */
  default Optional<Instant> getOptionalInstant(String column) {
    return Optional.ofNullable(getInstant(column));
  }

  /**
   * Reads an optional {@link LocalDate} column value.
   *
   * @param column Column name or label.
   * @return Optional local date value.
   */
  default Optional<LocalDate> getOptionalLocalDate(String column) {
    return Optional.ofNullable(getLocalDate(column));
  }

  /**
   * Reads an optional {@link LocalDateTime} column value.
   *
   * @param column Column name or label.
   * @return Optional local date-time value.
   */
  default Optional<LocalDateTime> getOptionalLocalDateTime(String column) {
    return Optional.ofNullable(getLocalDateTime(column));
  }

  /**
   * Reads an optional {@link UUID} column value.
   *
   * @param column Column name or label.
   * @return Optional UUID value.
   */
  default Optional<UUID> getOptionalUuid(String column) {
    return Optional.ofNullable(getUuid(column));
  }

  /**
   * Reads an optional {@code byte[]} column value.
   *
   * @param column Column name or label.
   * @return Optional byte array value.
   */
  default Optional<byte[]> getOptionalBytes(String column) {
    return Optional.ofNullable(getBytes(column));
  }
}
