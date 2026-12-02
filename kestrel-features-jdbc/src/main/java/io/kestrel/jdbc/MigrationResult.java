package io.kestrel.jdbc;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

/**
 * Immutable summary returned after executing {@link DatabaseMigrations#migrate(Database)}.
 *
 * @param appliedCount Number of newly applied migrations in this run.
 * @param alreadyAppliedCount Number of migrations already recorded in the history table.
 * @param currentVersion Highest migration version present in the database after this run ({@code 0}
 *     if none).
 * @param applied Details of each migration applied during this run, in execution order.
 */
public record MigrationResult(
    int appliedCount, int alreadyAppliedCount, int currentVersion, List<AppliedMigration> applied) {

  /** Compact constructor defensively copying {@code applied}. */
  public MigrationResult {
    applied = List.copyOf(Objects.requireNonNull(applied, "applied must not be null"));
  }

  /**
   * Execution details for a single newly applied migration.
   *
   * @param version Applied migration version.
   * @param description Applied migration description.
   * @param checksum Verified SHA-256 checksum.
   * @param executionTime Elapsed execution time.
   */
  public record AppliedMigration(
      int version, String description, String checksum, Duration executionTime) {

    /** Compact constructor validating non-null components. */
    public AppliedMigration {
      Objects.requireNonNull(description, "description must not be null");
      Objects.requireNonNull(checksum, "checksum must not be null");
      Objects.requireNonNull(executionTime, "executionTime must not be null");
    }
  }
}
