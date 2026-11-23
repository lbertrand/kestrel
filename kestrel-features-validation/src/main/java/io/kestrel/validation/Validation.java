package io.kestrel.validation;

import java.util.Objects;
import java.util.function.BiConsumer;

/** Entry point for creating zero-reflection programmatic {@link Validator} instances. */
public final class Validation {

  private Validation() {}

  /**
   * Creates a new {@link ValidationContext} for imperative validation checks.
   *
   * @return A fresh {@link ValidationContext}.
   */
  public static ValidationContext check() {
    return new ValidationContext();
  }

  /**
   * Builds a {@link Validator} from a rule block receiving the target value and a {@link
   * ValidationContext}.
   *
   * @param rules Rule consumer populated against {@link ValidationContext}.
   * @param <T> The validated type.
   * @return A reusable {@link Validator}.
   */
  public static <T> Validator<T> of(BiConsumer<T, ValidationContext> rules) {
    Objects.requireNonNull(rules, "rules must not be null");
    return value -> {
      ValidationContext ctx = check();
      if (value == null) {
        ctx.add("value", "must not be null", "NotNull");
      } else {
        rules.accept(value, ctx);
      }
      return ctx.violations();
    };
  }

  /**
   * Performs a lightweight, zero-backtracking email format check.
   *
   * @param value The candidate string (null values return {@code false}).
   * @return {@code true} if {@code value} has a valid {@code local@domain.tld} structure.
   */
  public static boolean isValidEmail(String value) {
    if (value == null || value.isEmpty() || containsWhitespace(value)) {
      return false;
    }
    int at = value.indexOf('@');
    if (at <= 0 || at != value.lastIndexOf('@') || at >= value.length() - 1) {
      return false;
    }
    String domain = value.substring(at + 1);
    return hasValidDomainLabels(domain);
  }

  private static boolean containsWhitespace(String text) {
    for (int i = 0; i < text.length(); i++) {
      if (Character.isWhitespace(text.charAt(i))) {
        return true;
      }
    }
    return false;
  }

  private static boolean hasValidDomainLabels(String domain) {
    int dot = domain.indexOf('.');
    if (dot <= 0 || domain.endsWith(".")) {
      return false;
    }
    int start = 0;
    while (start < domain.length()) {
      int nextDot = domain.indexOf('.', start);
      int end = nextDot < 0 ? domain.length() : nextDot;
      if (end == start) {
        return false;
      }
      start = end + 1;
    }
    return true;
  }
}
