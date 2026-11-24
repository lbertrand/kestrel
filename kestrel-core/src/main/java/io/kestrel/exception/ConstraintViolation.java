package io.kestrel.exception;

import org.jspecify.annotations.Nullable;

/**
 * Describes a single field or parameter constraint failure.
 *
 * @param field The field or parameter path that failed validation.
 * @param message Human-readable validation failure description.
 * @param rule Optional constraint rule name (for example {@code "NotBlank"} or {@code "Min"}).
 */
public record ConstraintViolation(String field, String message, @Nullable String rule) {

  /** Validates required violation components. */
  public ConstraintViolation {
    if (field == null || field.isBlank()) {
      throw new IllegalArgumentException("field must not be blank");
    }
    if (message == null || message.isBlank()) {
      throw new IllegalArgumentException("message must not be blank");
    }
  }

  /**
   * Convenience constructor without an explicit rule name.
   *
   * @param field The field or parameter path that failed validation.
   * @param message Human-readable validation failure description.
   */
  public ConstraintViolation(String field, String message) {
    this(field, message, null);
  }
}
