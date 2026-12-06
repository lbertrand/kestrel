package io.kestrel.validation;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import io.kestrel.exception.ConstraintViolation;
import io.kestrel.exception.KestrelConstraintException;

import org.jspecify.annotations.Nullable;

/**
 * Fluent programmatic validation accumulator that allocates a backing list lazily only when a
 * constraint fails.
 */
public final class ValidationContext {

  private @Nullable List<ConstraintViolation> violations;

  ValidationContext() {}

  /** Records a non-null constraint check. */
  public ValidationContext notNull(String field, @Nullable Object value) {
    return notNull(field, value, "must not be null");
  }

  /** Records a non-null constraint check with a custom message. */
  public ValidationContext notNull(String field, @Nullable Object value, String message) {
    if (value == null) {
      add(field, message, "NotNull");
    }
    return this;
  }

  /** Records a non-blank string constraint check. */
  public ValidationContext notBlank(String field, @Nullable String value) {
    return notBlank(field, value, "must not be blank");
  }

  /** Records a non-blank string constraint check with a custom message. */
  public ValidationContext notBlank(String field, @Nullable String value, String message) {
    if (value == null || value.isBlank()) {
      add(field, message, "NotBlank");
    }
    return this;
  }

  /** Records a non-empty string constraint check. */
  public ValidationContext notEmpty(String field, @Nullable String value) {
    if (value == null || value.isEmpty()) {
      add(field, "must not be empty", "NotEmpty");
    }
    return this;
  }

  /** Records a non-empty collection constraint check. */
  public ValidationContext notEmpty(String field, @Nullable Collection<?> value) {
    if (value == null || value.isEmpty()) {
      add(field, "must not be empty", "NotEmpty");
    }
    return this;
  }

  /** Records a non-empty map constraint check. */
  public ValidationContext notEmpty(String field, @Nullable Map<?, ?> value) {
    if (value == null || value.isEmpty()) {
      add(field, "must not be empty", "NotEmpty");
    }
    return this;
  }

  /** Records a string length bounds check ({@code min}..{@code max}, ignoring {@code null}). */
  public ValidationContext size(String field, @Nullable String value, int min, int max) {
    if (value != null && (value.length() < min || value.length() > max)) {
      add(field, "size must be between " + min + " and " + max, "Size");
    }
    return this;
  }

  /** Records a collection size bounds check ({@code min}..{@code max}, ignoring {@code null}). */
  public ValidationContext size(String field, @Nullable Collection<?> value, int min, int max) {
    if (value != null && (value.size() < min || value.size() > max)) {
      add(field, "size must be between " + min + " and " + max, "Size");
    }
    return this;
  }

  /** Records a map size bounds check ({@code min}..{@code max}, ignoring {@code null}). */
  public ValidationContext size(String field, @Nullable Map<?, ?> value, int min, int max) {
    if (value != null && (value.size() < min || value.size() > max)) {
      add(field, "size must be between " + min + " and " + max, "Size");
    }
    return this;
  }

  /** Records a minimum integer value check. */
  public ValidationContext min(String field, long value, long min) {
    if (value < min) {
      add(field, "must be greater than or equal to " + min, "Min");
    }
    return this;
  }

  /** Records a minimum floating-point value check. */
  public ValidationContext min(String field, double value, double min) {
    if (!(value >= min)) {
      add(field, "must be greater than or equal to " + min, "Min");
    }
    return this;
  }

  /** Records a maximum integer value check. */
  public ValidationContext max(String field, long value, long max) {
    if (value > max) {
      add(field, "must be less than or equal to " + max, "Max");
    }
    return this;
  }

  /** Records a maximum floating-point value check. */
  public ValidationContext max(String field, double value, double max) {
    if (!(value <= max)) {
      add(field, "must be less than or equal to " + max, "Max");
    }
    return this;
  }

  /** Records a strictly positive integer check ({@code > 0}). */
  public ValidationContext positive(String field, long value) {
    if (value <= 0L) {
      add(field, "must be greater than 0", "Positive");
    }
    return this;
  }

  /** Records a strictly positive floating-point check ({@code > 0}). */
  public ValidationContext positive(String field, double value) {
    if (!(value > 0.0d)) {
      add(field, "must be greater than 0", "Positive");
    }
    return this;
  }

  /** Records a non-negative integer check ({@code >= 0}). */
  public ValidationContext positiveOrZero(String field, long value) {
    if (value < 0L) {
      add(field, "must be greater than or equal to 0", "PositiveOrZero");
    }
    return this;
  }

  /** Records a non-negative floating-point check ({@code >= 0}). */
  public ValidationContext positiveOrZero(String field, double value) {
    if (!(value >= 0.0d)) {
      add(field, "must be greater than or equal to 0", "PositiveOrZero");
    }
    return this;
  }

  /** Records a regex match check (ignoring {@code null}). */
  public ValidationContext pattern(
      String field, @Nullable String value, Pattern pattern, String message) {
    Objects.requireNonNull(pattern, "pattern must not be null");
    if (value != null && !pattern.matcher(value).matches()) {
      add(field, message, "Pattern");
    }
    return this;
  }

  /** Records an email format check (ignoring {@code null}). */
  public ValidationContext email(String field, @Nullable String value) {
    return email(field, value, "must be a well-formed email address");
  }

  /** Records an email format check with a custom message (ignoring {@code null}). */
  public ValidationContext email(String field, @Nullable String value, String message) {
    if (value != null && !Validation.isValidEmail(value)) {
      add(field, message, "Email");
    }
    return this;
  }

  /**
   * Validates a nested object with {@code validator} when non-null, prefixing each reported field
   * with {@code prefix + "."}.
   */
  public <T> ValidationContext nested(String prefix, @Nullable T value, Validator<T> validator) {
    Objects.requireNonNull(validator, "validator must not be null");
    if (value == null) {
      return this;
    }
    for (ConstraintViolation v : validator.validate(value)) {
      add(prefix + "." + v.field(), v.message(), v.rule());
    }
    return this;
  }

  /** Adds a constraint violation directly. */
  public ValidationContext add(String field, String message, @Nullable String rule) {
    if (violations == null) {
      violations = new ArrayList<>();
    }
    violations.add(new ConstraintViolation(field, message, rule));
    return this;
  }

  /** Returns {@code true} when no violations have been recorded. */
  public boolean isValid() {
    return violations == null || violations.isEmpty();
  }

  /** Returns an immutable snapshot of recorded violations. */
  public List<ConstraintViolation> violations() {
    return violations == null ? List.of() : List.copyOf(violations);
  }

  /** Throws {@link KestrelConstraintException} if any violations were recorded. */
  public void throwIfInvalid() {
    if (!isValid()) {
      throw new KestrelConstraintException(violations());
    }
  }
}
