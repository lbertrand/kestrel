package io.kestrel.jdbc;

/** Transaction-scoped handle passed to {@link Database#inTransaction} callbacks. */
public interface Transaction extends QueryOperations {

  /** Marks the active transaction so it is rolled back when the callback completes. */
  void setRollbackOnly();

  /**
   * Returns whether this transaction has been marked for rollback.
   *
   * @return {@code true} if rollback-only has been requested.
   */
  boolean isRollbackOnly();
}
