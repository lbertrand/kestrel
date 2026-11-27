package io.kestrel.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.lang.reflect.Type;
import java.sql.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.kestrel.KestrelRequest;
import io.kestrel.testing.KestrelGuardrails.Rule;
import io.kestrel.testing.KestrelGuardrails.Violation;

import org.junit.jupiter.api.Test;

class KestrelGuardrailsTest {

  static final class CleanFixture {
    private static final String NAME = "clean";
    private final Type genericType = String.class;

    String greet() {
      return NAME + genericType.getTypeName();
    }
  }

  static final class SyncFixture {
    synchronized String locked() {
      return "ok";
    }
  }

  static final class ThreadLocalFixture {
    private static final ThreadLocal<String> TL = new ThreadLocal<>();

    String read() {
      return TL.get();
    }
  }

  static final class LegacyPoolFixture {
    ExecutorService pool() {
      return Executors.newFixedThreadPool(2);
    }
  }

  @SuppressWarnings("NonFinalStaticField")
  static final class MutableStaticFixture {
    private static String mutable = "x";
    private static final HashMap<String, String> MAP = new HashMap<>();

    String value() {
      return mutable + MAP.size();
    }
  }

  static final class LegacyDateFixture {
    private final Date created = new Date(0L);

    Date created() {
      return created;
    }
  }

  static final class PublicMutableFixture {
    public String name = "mutable";
  }

  static final class OptionalFieldFixture {
    private final Optional<String> maybe = Optional.empty();

    Optional<String> maybe() {
      return maybe;
    }
  }

  static final class ReflectionFixture {
    Method[] inspect() {
      return CleanFixture.class.getDeclaredMethods();
    }
  }

  static final class InternalLeakFixture {
    String header(io.helidon.webserver.http.ServerRequest req) {
      return req.path().path();
    }
  }

  static final class StdoutFixture {
    void log() {
      System.out.println("stdout");
    }
  }

  @Test
  void cleanFixturePassesAllRules() {
    assertThat(KestrelGuardrails.forClasses(CleanFixture.class).evaluate()).isEmpty();
    KestrelGuardrails.forClasses(CleanFixture.class).check();
  }

  @Test
  void detectsAllTenGuardrailRules() {
    assertViolation(SyncFixture.class, Rule.NO_SYNCHRONIZED_METHODS);
    assertViolation(ThreadLocalFixture.class, Rule.NO_THREAD_LOCAL);
    assertViolation(LegacyPoolFixture.class, Rule.NO_LEGACY_THREAD_POOLS);
    assertViolation(MutableStaticFixture.class, Rule.NO_MUTABLE_STATIC_FIELDS);
    assertViolation(LegacyDateFixture.class, Rule.NO_LEGACY_MUTABLE_OR_DATE_FIELDS);
    assertViolation(PublicMutableFixture.class, Rule.NO_PUBLIC_MUTABLE_FIELDS);
    assertViolation(OptionalFieldFixture.class, Rule.NO_OPTIONAL_FIELDS);
    assertViolation(ReflectionFixture.class, Rule.NO_RUNTIME_REFLECTION);
    assertViolation(InternalLeakFixture.class, Rule.NO_INTERNAL_FRAMEWORK_LEAKS);
    assertViolation(StdoutFixture.class, Rule.NO_STDOUT_OR_STDERR);
  }

  @Test
  void supportsFluentFilteringAndPackageScanning() {
    List<Violation> filtered =
        KestrelGuardrails.forClasses(SyncFixture.class)
            .excludingRules(Rule.NO_SYNCHRONIZED_METHODS)
            .evaluate();
    assertThat(filtered).isEmpty();

    List<Violation> onlyStdout =
        KestrelGuardrails.forClasses(StdoutFixture.class)
            .withRules(Set.of(Rule.NO_STDOUT_OR_STDERR))
            .evaluate();
    assertThat(onlyStdout)
        .isNotEmpty()
        .allSatisfy(v -> assertThat(v.rule()).isEqualTo(Rule.NO_STDOUT_OR_STDERR));

    KestrelGuardrails.forPackages("io.kestrel.testing")
        .withRules(Rule.NO_SYNCHRONIZED_METHODS)
        .check();

    KestrelGuardrails.forPackages("io.kestrel.testing")
        .includeTests()
        .excludingPackages("io.kestrel.testing..")
        .withRules(Rule.NO_SYNCHRONIZED_METHODS);

    KestrelGuardrails.check("io.kestrel.exception");
    KestrelGuardrails.forPackages("io.kestrel.testing")
        .withRules(Rule.NO_SYNCHRONIZED_METHODS)
        .excludingPackages("io.kestrel.testing.nonexistent..")
        .check();
  }

  @Test
  void rejectsInvalidInputsAndEmptyClassScope() {
    assertThatThrownBy(() -> KestrelGuardrails.forPackages())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> KestrelGuardrails.forPackages(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> KestrelGuardrails.forClasses())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> KestrelGuardrails.forClasses(CleanFixture.class).withRules())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> KestrelGuardrails.forClasses(CleanFixture.class).withRules(Set.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> KestrelGuardrails.forClasses(CleanFixture.class).excludingRules(Rule.values()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> KestrelGuardrails.forClasses(CleanFixture.class).excludingPackages())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> KestrelGuardrails.forClasses(CleanFixture.class).excludingPackages(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Violation(Rule.NO_STDOUT_OR_STDERR, " "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> KestrelGuardrails.check("io.kestrel.does.not.exist"))
        .isInstanceOf(IllegalStateException.class);
    assertThat(KestrelRequest.class).isNotNull();
  }

  private static void assertViolation(Class<?> fixture, Rule rule) {
    KestrelGuardrails guardrails = KestrelGuardrails.forClasses(fixture).withRules(rule);
    List<Violation> violations = guardrails.evaluate();
    assertThat(violations)
        .as("Expected %s violation for %s", rule, fixture.getSimpleName())
        .isNotEmpty()
        .allSatisfy(v -> assertThat(v.rule()).isEqualTo(rule));
    assertThatThrownBy(guardrails::check)
        .isInstanceOf(AssertionError.class)
        .hasMessageContaining(rule.name());
  }
}
