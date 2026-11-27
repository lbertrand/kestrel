package io.kestrel.testing;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Programmatic-mode architecture, virtual-thread, immutability, and null-safety guardrails.
 *
 * <p>Provides JUnit-friendly, zero-configuration verification for programmatic Kestrel
 * applications:
 *
 * <pre>{@code
 * @Test
 * void applicationRespectsKestrelGuardrails() {
 *   KestrelGuardrails.check("com.myapp");
 * }
 * }</pre>
 */
public final class KestrelGuardrails {

  /** Guardrail rules checked against user application classes. */
  public enum Rule {
    NO_SYNCHRONIZED_METHODS,
    NO_THREAD_LOCAL,
    NO_LEGACY_THREAD_POOLS,
    NO_MUTABLE_STATIC_FIELDS,
    NO_LEGACY_MUTABLE_OR_DATE_FIELDS,
    NO_PUBLIC_MUTABLE_FIELDS,
    NO_OPTIONAL_FIELDS,
    NO_RUNTIME_REFLECTION,
    NO_INTERNAL_FRAMEWORK_LEAKS,
    NO_STDOUT_OR_STDERR
  }

  /** Individual guardrail violation reported by {@link #evaluate()}. */
  public record Violation(Rule rule, String message) {
    public Violation {
      Objects.requireNonNull(rule, "rule must not be null");
      if (message == null || message.isBlank()) {
        throw new IllegalArgumentException("message must not be null or blank");
      }
    }
  }

  private final List<String> basePackages;
  private final List<Class<?>> targetClasses;
  private final EnumSet<Rule> rules;
  private final Set<String> excludedPackages;
  private final boolean includeTests;

  private KestrelGuardrails(
      List<String> basePackages,
      List<Class<?>> targetClasses,
      EnumSet<Rule> rules,
      Set<String> excludedPackages,
      boolean includeTests) {
    this.basePackages = List.copyOf(basePackages);
    this.targetClasses = List.copyOf(targetClasses);
    this.rules = EnumSet.copyOf(rules);
    this.excludedPackages = Set.copyOf(excludedPackages);
    this.includeTests = includeTests;
  }

  /** Verifies all guardrail rules against {@code basePackages}, throwing {@link AssertionError}. */
  public static void check(String... basePackages) {
    forPackages(basePackages).check();
  }

  /** Evaluates all enabled rules and throws {@link AssertionError} if any violations are found. */
  public void check() {
    List<Violation> violations = evaluate();
    if (violations.isEmpty()) {
      return;
    }
    Map<Rule, List<String>> grouped = new LinkedHashMap<>();
    for (Violation violation : violations) {
      grouped
          .computeIfAbsent(violation.rule(), ignored -> new java.util.ArrayList<>())
          .add(violation.message());
    }
    StringBuilder report =
        new StringBuilder("KestrelGuardrails detected architectural violations:");
    for (Map.Entry<Rule, List<String>> entry : grouped.entrySet()) {
      report.append(System.lineSeparator()).append('[').append(entry.getKey()).append(']');
      for (String message : entry.getValue()) {
        report.append(System.lineSeparator()).append("  - ").append(message);
      }
    }
    throw new AssertionError(report.toString());
  }

  /** Creates a configurable guardrail check targeting all classes under {@code basePackages}. */
  public static KestrelGuardrails forPackages(String... basePackages) {
    if (basePackages == null || basePackages.length == 0) {
      throw new IllegalArgumentException("At least one base package is required");
    }
    for (String pkg : basePackages) {
      if (pkg == null || pkg.isBlank()) {
        throw new IllegalArgumentException("Base package must not be null or blank");
      }
    }
    return new KestrelGuardrails(
        List.of(basePackages), List.of(), EnumSet.allOf(Rule.class), Set.of(), false);
  }

  /** Creates a configurable guardrail check targeting specific {@code classes}. */
  public static KestrelGuardrails forClasses(Class<?>... classes) {
    if (classes == null || classes.length == 0) {
      throw new IllegalArgumentException("At least one class is required");
    }
    for (Class<?> clazz : classes) {
      Objects.requireNonNull(clazz, "Target class must not be null");
    }
    return new KestrelGuardrails(
        List.of(), List.of(classes), EnumSet.allOf(Rule.class), Set.of(), true);
  }

  /** Returns a copy running only the specified {@code rules}. */
  public KestrelGuardrails withRules(Rule... rules) {
    if (rules == null || rules.length == 0) {
      throw new IllegalArgumentException("At least one rule is required");
    }
    return withRules(Set.copyOf(Arrays.asList(rules)));
  }

  /** Returns a copy running only the specified {@code rules}. */
  public KestrelGuardrails withRules(Set<Rule> rules) {
    if (rules == null || rules.isEmpty()) {
      throw new IllegalArgumentException("At least one rule is required");
    }
    return new KestrelGuardrails(
        basePackages, targetClasses, EnumSet.copyOf(rules), excludedPackages, includeTests);
  }

  /** Returns a copy excluding the specified {@code rules}. */
  public KestrelGuardrails excludingRules(Rule... rules) {
    Objects.requireNonNull(rules, "rules must not be null");
    EnumSet<Rule> updated = EnumSet.copyOf(this.rules);
    for (Rule rule : rules) {
      updated.remove(Objects.requireNonNull(rule, "rule must not be null"));
    }
    if (updated.isEmpty()) {
      throw new IllegalArgumentException("At least one rule must remain enabled");
    }
    return new KestrelGuardrails(
        basePackages, targetClasses, updated, excludedPackages, includeTests);
  }

  /** Returns a copy excluding classes matching ArchUnit package patterns (e.g. {@code ..gen..}). */
  public KestrelGuardrails excludingPackages(String... packagePatterns) {
    if (packagePatterns == null || packagePatterns.length == 0) {
      throw new IllegalArgumentException("At least one package pattern is required");
    }
    for (String pattern : packagePatterns) {
      if (pattern == null || pattern.isBlank()) {
        throw new IllegalArgumentException("Package pattern must not be null or blank");
      }
    }
    Set<String> merged = new java.util.LinkedHashSet<>(excludedPackages);
    merged.addAll(Arrays.asList(packagePatterns));
    return new KestrelGuardrails(basePackages, targetClasses, rules, merged, includeTests);
  }

  /** Returns a copy that also includes test classes when scanning packages. */
  public KestrelGuardrails includeTests() {
    return new KestrelGuardrails(basePackages, targetClasses, rules, excludedPackages, true);
  }

  /** Evaluates all enabled rules and returns an immutable list of violations. */
  public List<Violation> evaluate() {
    return GuardrailRules.evaluate(
        basePackages, targetClasses, rules, excludedPackages, includeTests);
  }
}
