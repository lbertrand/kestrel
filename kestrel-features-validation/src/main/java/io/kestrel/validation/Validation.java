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

  private static final int MAX_EMAIL_LENGTH = 254;
  private static final int MAX_LOCAL_LENGTH = 64;
  private static final int MAX_DOMAIN_LENGTH = 253;
  private static final int MAX_LABEL_LENGTH = 63;

  /**
   * Performs a lightweight, zero-backtracking email format check.
   *
   * @param value The candidate string (null values return {@code false}).
   * @return {@code true} if {@code value} has a valid {@code local@domain.tld} structure.
   */
  public static boolean isValidEmail(String value) {
    if (value == null
        || value.isEmpty()
        || value.length() > MAX_EMAIL_LENGTH
        || containsControlOrWhitespace(value)) {
      return false;
    }
    int at = value.indexOf('@');
    if (at <= 0 || at != value.lastIndexOf('@') || at >= value.length() - 1) {
      return false;
    }
    String local = value.substring(0, at);
    String domain = value.substring(at + 1);
    return isValidLocalPart(local) && hasValidDomainLabels(domain);
  }

  private static boolean containsControlOrWhitespace(String text) {
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c <= 0x20 || c >= 0x7F) {
        return true;
      }
    }
    return false;
  }

  private static boolean isValidLocalPart(String local) {
    if (local.length() > MAX_LOCAL_LENGTH
        || local.startsWith(".")
        || local.endsWith(".")
        || local.contains("..")) {
      return false;
    }
    for (int i = 0; i < local.length(); i++) {
      if ("\"(),:;<>@[\\]".indexOf(local.charAt(i)) >= 0) {
        return false;
      }
    }
    return true;
  }

  private static boolean hasValidDomainLabels(String domain) {
    if (domain.length() > MAX_DOMAIN_LENGTH || domain.endsWith(".")) {
      return false;
    }
    int dot = domain.indexOf('.');
    if (dot <= 0) {
      return false;
    }
    int start = 0;
    while (start < domain.length()) {
      int nextDot = domain.indexOf('.', start);
      int end = nextDot < 0 ? domain.length() : nextDot;
      if (!isValidDomainLabel(domain, start, end)) {
        return false;
      }
      start = end + 1;
    }
    return true;
  }

  private static boolean isValidDomainLabel(String domain, int start, int end) {
    int len = end - start;
    if (len <= 0 || len > MAX_LABEL_LENGTH) {
      return false;
    }
    if (domain.charAt(start) == '-' || domain.charAt(end - 1) == '-') {
      return false;
    }
    for (int i = start; i < end; i++) {
      if (!isAsciiHostnameChar(domain.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  private static boolean isAsciiHostnameChar(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-';
  }
}
