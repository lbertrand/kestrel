package io.kestrel.validation;

import java.util.List;

import io.kestrel.exception.ConstraintViolation;
import io.kestrel.exception.KestrelConstraintException;

/**
 * Zero-reflection validator contract shared by programmatic validation and AOT-generated
 * validators.
 *
 * @param <T> The validated value type.
 */
@FunctionalInterface
public interface Validator<T> {

  /**
   * Validates {@code value} and returns all detected constraint violations (empty when valid).
   *
   * @param value The value to validate.
   * @return An immutable list of constraint violations.
   */
  List<ConstraintViolation> validate(T value);

  /**
   * Validates {@code value}, throwing {@link KestrelConstraintException} when invalid or returning
   * {@code value} unchanged when valid.
   *
   * @param value The value to validate.
   * @return The validated {@code value}.
   * @throws KestrelConstraintException If one or more constraints are violated.
   */
  default T validateOrThrow(T value) {
    List<ConstraintViolation> violations = validate(value);
    if (!violations.isEmpty()) {
      throw new KestrelConstraintException(violations);
    }
    return value;
  }
}
