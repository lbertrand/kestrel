package io.kestrel.httpclient;

import java.time.Duration;

import io.kestrel.Config;
import io.kestrel.concurrency.Bulkhead;

/** Zero-reflection {@link Config} binder for {@link HttpClientConfig} and resilience policies. */
final class HttpClientConfigLoader {

  private HttpClientConfigLoader() {}

  static void applyConfig(HttpClientConfig.Builder builder, Config config, String prefix) {
    Config scoped = config.prefixed(prefix);
    scoped.getString("base-url").ifPresent(builder::baseUrl);
    scoped.getDuration("connect-timeout").ifPresent(builder::connectTimeout);
    scoped.getDuration("request-timeout").ifPresent(builder::requestTimeout);
    scoped.getBoolean("propagate-trace-context").ifPresent(builder::propagateTraceContext);
    scoped.getBoolean("follow-redirects").ifPresent(builder::followRedirects);
    scoped.getInt("max-response-body-bytes").ifPresent(builder::maxResponseBodyBytes);
    scoped.getInt("max-redirects").ifPresent(builder::maxRedirects);
    applyRetryConfig(builder, scoped.prefixed("retry"));
    applyCircuitBreakerConfig(builder, scoped.prefixed("circuit-breaker"), prefix);
    applyBulkheadConfig(builder, scoped.prefixed("bulkhead"), prefix);
  }

  private static void applyRetryConfig(HttpClientConfig.Builder builder, Config retryCfg) {
    if (!hasAnyKey(
        retryCfg,
        "max-attempts",
        "initial-backoff",
        "max-backoff",
        "multiplier",
        "jitter",
        "retry-non-idempotent")) {
      return;
    }
    RetryPolicy.Builder rb = RetryPolicy.builder();
    retryCfg.getInt("max-attempts").ifPresent(rb::maxAttempts);
    retryCfg.getDuration("initial-backoff").ifPresent(rb::initialBackoff);
    retryCfg.getDuration("max-backoff").ifPresent(rb::maxBackoff);
    retryCfg.getDouble("multiplier").ifPresent(rb::multiplier);
    retryCfg.getDouble("jitter").ifPresent(rb::jitterFactor);
    retryCfg.getBoolean("retry-non-idempotent").ifPresent(rb::retryNonIdempotent);
    builder.retryPolicy(rb.build());
  }

  private static void applyCircuitBreakerConfig(
      HttpClientConfig.Builder builder, Config cbCfg, String prefix) {
    if (!hasAnyKey(cbCfg, "failure-threshold", "open-duration", "half-open-max-calls")) {
      return;
    }
    String name = prefix.isBlank() ? "http-client" : prefix;
    CircuitBreaker.Builder cb = CircuitBreaker.builder(name);
    cbCfg.getInt("failure-threshold").ifPresent(cb::failureThreshold);
    cbCfg.getDuration("open-duration").ifPresent(cb::openDuration);
    cbCfg.getInt("half-open-max-calls").ifPresent(cb::halfOpenMaxCalls);
    builder.circuitBreaker(cb.build());
  }

  private static void applyBulkheadConfig(
      HttpClientConfig.Builder builder, Config bhCfg, String prefix) {
    if (!hasAnyKey(bhCfg, "max-concurrent", "max-wait")) {
      return;
    }
    String name = prefix.isBlank() ? "http-client" : prefix;
    int maxConcurrent = bhCfg.getInt("max-concurrent").orElse(16);
    Duration maxWait = bhCfg.getDuration("max-wait").orElse(Duration.ZERO);
    builder.bulkhead(Bulkhead.of(name, maxConcurrent, maxWait));
  }

  private static boolean hasAnyKey(Config scoped, String... keys) {
    for (String key : keys) {
      if (scoped.getString(key).isPresent()) {
        return true;
      }
    }
    return false;
  }
}
