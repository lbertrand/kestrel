package io.kestrel.jdbc;

import java.sql.SQLException;

import org.jspecify.annotations.Nullable;

/** Unchecked exception thrown when a JDBC database or mapping operation fails. */
public class DatabaseException extends RuntimeException {

  private final @Nullable String sqlState;
  private final int errorCode;

  /**
   * Creates a {@code DatabaseException} with a detail message.
   *
   * @param message Detail message.
   */
  public DatabaseException(String message) {
    super(message);
    this.sqlState = null;
    this.errorCode = 0;
  }

  /**
   * Creates a {@code DatabaseException} with a detail message and underlying cause.
   *
   * @param message Detail message.
   * @param cause Underlying exception.
   */
  public DatabaseException(String message, Throwable cause) {
    super(message, cause);
    if (cause instanceof SQLException sqlException) {
      this.sqlState = sqlException.getSQLState();
      this.errorCode = sqlException.getErrorCode();
    } else {
      this.sqlState = null;
      this.errorCode = 0;
    }
  }

  /**
   * Returns the SQLState associated with the underlying {@link SQLException}, if available.
   *
   * @return The SQLState string, or {@code null}.
   */
  public @Nullable String sqlState() {
    return sqlState;
  }

  /**
   * Returns the vendor-specific error code from the underlying {@link SQLException}, or {@code 0}.
   *
   * @return The error code.
   */
  public int errorCode() {
    return errorCode;
  }
}
