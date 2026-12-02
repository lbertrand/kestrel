package io.kestrel.jdbc;

/**
 * Exception thrown when a schema migration is invalid, fails checksum or ordering validation, or
 * fails during SQL execution.
 */
public class MigrationException extends DatabaseException {

  /**
   * Creates a new {@link MigrationException} with the given message.
   *
   * @param message Failure description.
   */
  public MigrationException(String message) {
    super(message);
  }

  /**
   * Creates a new {@link MigrationException} with the given message and cause.
   *
   * @param message Failure description.
   * @param cause Underlying failure cause.
   */
  public MigrationException(String message, Throwable cause) {
    super(message, cause);
  }
}
