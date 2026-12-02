package io.kestrel.concurrency;

/**
 * Unchecked exception thrown when a {@link Bulkhead} has reached its maximum concurrency limit and
 * no permit becomes available within its configured wait timeout.
 */
public class BulkheadFullException extends RuntimeException {

  private final String bulkheadName;
  private final int maxConcurrent;

  /**
   * Creates a new {@link BulkheadFullException}.
   *
   * @param bulkheadName Name of the saturated bulkhead.
   * @param maxConcurrent Configured maximum concurrent executions.
   */
  public BulkheadFullException(String bulkheadName, int maxConcurrent) {
    super("Bulkhead '" + bulkheadName + "' is full (maxConcurrent=" + maxConcurrent + ")");
    this.bulkheadName = bulkheadName;
    this.maxConcurrent = maxConcurrent;
  }

  /**
   * Returns the name of the bulkhead that rejected the execution.
   *
   * @return Bulkhead name.
   */
  public String bulkheadName() {
    return bulkheadName;
  }

  /**
   * Returns the maximum concurrency limit configured on the bulkhead.
   *
   * @return Maximum concurrent executions.
   */
  public int maxConcurrent() {
    return maxConcurrent;
  }
}
