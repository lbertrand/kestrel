package io.kestrel.aot.features.httpclient;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Bulkhead;
import io.kestrel.aot.httpclient.CircuitBreaker;
import io.kestrel.aot.httpclient.Retry;
import io.kestrel.aot.httpclient.Timeout;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time validator and JavaPoet expression builder for {@link Retry}, {@link CircuitBreaker},
 * {@link Bulkhead}, and {@link Timeout} on {@code @HttpClient} interfaces and methods.
 */
final class HttpClientResilienceValidator {

  private static final ClassName RETRY_POLICY =
      ClassName.get("io.kestrel.httpclient", "RetryPolicy");
  private static final ClassName CIRCUIT_BREAKER =
      ClassName.get("io.kestrel.httpclient", "CircuitBreaker");
  private static final ClassName RUNTIME_BULKHEAD =
      ClassName.get("io.kestrel.concurrency", "Bulkhead");

  private HttpClientResilienceValidator() {}

  static @Nullable RetrySpec parseRetry(
      @Nullable Retry ann, Element target, ProcessingEnvironment env, boolean[] hadError) {
    if (ann == null) {
      return null;
    }
    Duration initial =
        parsePositiveDuration(ann.initialBackoff(), "@Retry initialBackoff", target, env, hadError);
    Duration max =
        parsePositiveDuration(ann.maxBackoff(), "@Retry maxBackoff", target, env, hadError);
    if (initial == null
        || max == null
        || !validateRetryBounds(ann, initial, max, target, env, hadError)) {
      return null;
    }
    Set<Integer> statuses = parseStatuses(ann.statuses(), target, env, hadError);
    if (statuses == null) {
      return null;
    }
    return new RetrySpec(
        ann.maxAttempts(),
        initial,
        max,
        ann.multiplier(),
        ann.jitter(),
        statuses,
        ann.retryOnNetworkErrors(),
        ann.retryNonIdempotent());
  }

  private static boolean validateRetryBounds(
      Retry ann,
      Duration initial,
      Duration max,
      Element target,
      ProcessingEnvironment env,
      boolean[] hadError) {
    if (ann.maxAttempts() < 1) {
      error(env, target, "@Retry maxAttempts must be >= 1: " + ann.maxAttempts(), hadError);
      return false;
    }
    if (max.compareTo(initial) < 0) {
      error(env, target, "@Retry maxBackoff must be >= initialBackoff", hadError);
      return false;
    }
    if (!Double.isFinite(ann.multiplier()) || ann.multiplier() < 1.0) {
      error(env, target, "@Retry multiplier must be >= 1.0: " + ann.multiplier(), hadError);
      return false;
    }
    if (!Double.isFinite(ann.jitter()) || ann.jitter() < 0.0 || ann.jitter() > 1.0) {
      error(env, target, "@Retry jitter must be in [0.0, 1.0]: " + ann.jitter(), hadError);
      return false;
    }
    return true;
  }

  private static @Nullable Set<Integer> parseStatuses(
      int[] rawStatuses, Element target, ProcessingEnvironment env, boolean[] hadError) {
    Set<Integer> statuses = new LinkedHashSet<>();
    for (int s : rawStatuses) {
      if (s < 100 || s > 599) {
        error(env, target, "@Retry contains invalid HTTP status code: " + s, hadError);
        return null;
      }
      statuses.add(s);
    }
    return Set.copyOf(statuses);
  }

  static @Nullable BreakerSpec parseCircuitBreaker(
      @Nullable CircuitBreaker ann,
      String defaultName,
      Element target,
      ProcessingEnvironment env,
      boolean[] hadError) {
    if (ann == null) {
      return null;
    }
    if (ann.failureThreshold() < 1) {
      error(
          env,
          target,
          "@CircuitBreaker failureThreshold must be >= 1: " + ann.failureThreshold(),
          hadError);
      return null;
    }
    if (ann.halfOpenMaxCalls() < 1) {
      error(
          env,
          target,
          "@CircuitBreaker halfOpenMaxCalls must be >= 1: " + ann.halfOpenMaxCalls(),
          hadError);
      return null;
    }
    Duration openDuration =
        parsePositiveDuration(
            ann.openDuration(), "@CircuitBreaker openDuration", target, env, hadError);
    if (openDuration == null) {
      return null;
    }
    String name = ann.name().isBlank() ? defaultName : ann.name().trim();
    return new BreakerSpec(name, ann.failureThreshold(), openDuration, ann.halfOpenMaxCalls());
  }

  static @Nullable BulkheadSpec parseBulkhead(
      @Nullable Bulkhead ann,
      String defaultName,
      Element target,
      ProcessingEnvironment env,
      boolean[] hadError) {
    if (ann == null) {
      return null;
    }
    if (ann.maxConcurrent() < 1) {
      error(env, target, "@Bulkhead maxConcurrent must be >= 1: " + ann.maxConcurrent(), hadError);
      return null;
    }
    Duration maxWait =
        parseNonNegativeDuration(ann.maxWait(), "@Bulkhead maxWait", target, env, hadError);
    if (maxWait == null) {
      return null;
    }
    String name = ann.name().isBlank() ? defaultName : ann.name().trim();
    return new BulkheadSpec(name, ann.maxConcurrent(), maxWait);
  }

  static @Nullable Duration parseTimeout(
      @Nullable Timeout ann, Element target, ProcessingEnvironment env, boolean[] hadError) {
    if (ann == null) {
      return null;
    }
    return parsePositiveDuration(ann.value(), "@Timeout value", target, env, hadError);
  }

  static CodeBlock buildRetryExpr(RetrySpec spec) {
    CodeBlock.Builder cb =
        CodeBlock.builder()
            .add("$T.builder().maxAttempts($L)", RETRY_POLICY, spec.maxAttempts())
            .add(".initialBackoff($L)", durationExpr(spec.initialBackoff()))
            .add(".maxBackoff($L)", durationExpr(spec.maxBackoff()))
            .add(".multiplier($L)", spec.multiplier())
            .add(".jitterFactor($L)", spec.jitter())
            .add(".retryOnNetworkErrors($L)", spec.retryOnNetworkErrors())
            .add(".retryNonIdempotent($L)", spec.retryNonIdempotent());
    if (spec.statuses().isEmpty()) {
      cb.add(".retryOnStatuses($T.of())", Set.class);
    } else {
      cb.add(".retryOnStatuses($T.of(", Set.class);
      int idx = 0;
      for (int status : spec.statuses()) {
        if (idx++ > 0) {
          cb.add(", ");
        }
        cb.add("$L", status);
      }
      cb.add("))");
    }
    return cb.add(".build()").build();
  }

  static CodeBlock buildBreakerExpr(BreakerSpec spec) {
    return CodeBlock.of(
        "$T.builder($S).failureThreshold($L).openDuration($L).halfOpenMaxCalls($L).build()",
        CIRCUIT_BREAKER,
        spec.name(),
        spec.failureThreshold(),
        durationExpr(spec.openDuration()),
        spec.halfOpenMaxCalls());
  }

  static CodeBlock buildBulkheadExpr(BulkheadSpec spec) {
    if (spec.maxWait().isZero()) {
      return CodeBlock.of("$T.of($S, $L)", RUNTIME_BULKHEAD, spec.name(), spec.maxConcurrent());
    }
    return CodeBlock.of(
        "$T.of($S, $L, $L)",
        RUNTIME_BULKHEAD,
        spec.name(),
        spec.maxConcurrent(),
        durationExpr(spec.maxWait()));
  }

  static CodeBlock durationExpr(Duration d) {
    return CodeBlock.of("$T.ofNanos($LL)", Duration.class, d.toNanos());
  }

  private static @Nullable Duration parsePositiveDuration(
      String raw, String label, Element target, ProcessingEnvironment env, boolean[] hadError) {
    Duration parsed = parseNonNegativeDuration(raw, label, target, env, hadError);
    if (parsed != null && parsed.isZero()) {
      error(env, target, label + " must be positive: " + raw, hadError);
      return null;
    }
    return parsed;
  }

  private static @Nullable Duration parseNonNegativeDuration(
      String raw, String label, Element target, ProcessingEnvironment env, boolean[] hadError) {
    if (raw.isBlank()) {
      error(env, target, label + " must not be blank", hadError);
      return null;
    }
    try {
      Duration d = Duration.parse(raw.trim());
      if (d.isNegative()) {
        error(env, target, label + " must not be negative: " + raw, hadError);
        return null;
      }
      return d;
    } catch (DateTimeParseException e) {
      error(env, target, label + " must be a valid ISO-8601 duration: " + raw, hadError);
      return null;
    }
  }

  private static void error(
      ProcessingEnvironment env, Element target, String msg, boolean[] hadError) {
    hadError[0] = true;
    env.getMessager().printMessage(Diagnostic.Kind.ERROR, msg, target);
  }

  record RetrySpec(
      int maxAttempts,
      Duration initialBackoff,
      Duration maxBackoff,
      double multiplier,
      double jitter,
      Set<Integer> statuses,
      boolean retryOnNetworkErrors,
      boolean retryNonIdempotent) {}

  record BreakerSpec(
      String name, int failureThreshold, Duration openDuration, int halfOpenMaxCalls) {}

  record BulkheadSpec(String name, int maxConcurrent, Duration maxWait) {}
}
