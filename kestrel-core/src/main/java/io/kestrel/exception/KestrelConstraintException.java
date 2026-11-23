package io.kestrel.exception;

import java.util.List;
import java.util.Objects;

/**
 * Exception raised when request data or parameters violate one or more validation constraints.
 * Typically mapped to HTTP 400 (Bad Request) RFC 9457 Problem Details.
 */
public class KestrelConstraintException extends RuntimeException {

  private final List<ConstraintViolation> violations;

  /**
   * Creates a constraint exception with a summary message and structured violations.
   *
   * @param message Summary error message.
   * @param violations List of individual constraint violations.
   */
  public KestrelConstraintException(String message, List<ConstraintViolation> violations) {
    super(Objects.requireNonNull(message, "message must not be null"));
    this.violations =
        List.copyOf(Objects.requireNonNull(violations, "violations must not be null"));
  }

  /**
   * Creates a constraint exception with a default summary message and structured violations.
   *
   * @param violations List of individual constraint violations.
   */
  public KestrelConstraintException(List<ConstraintViolation> violations) {
    this("Request validation failed", violations);
  }

  /**
   * Creates a constraint exception for a single field violation.
   *
   * @param field The failing field or parameter name.
   * @param message Human-readable failure description.
   */
  public KestrelConstraintException(String field, String message) {
    this(
        "Validation failed for '" + field + "': " + message,
        List.of(new ConstraintViolation(field, message)));
  }

  /**
   * Returns the immutable list of constraint violations.
   *
   * @return The constraint violations.
   */
  public List<ConstraintViolation> violations() {
    return violations;
  }
}
