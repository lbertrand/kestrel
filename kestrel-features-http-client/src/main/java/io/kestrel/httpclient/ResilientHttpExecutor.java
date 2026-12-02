package io.kestrel.httpclient;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;

import io.kestrel.HttpMethod;
import io.kestrel.concurrency.Bulkhead;
import io.kestrel.concurrency.BulkheadFullException;
import io.kestrel.http.HttpHeaderNames;

import org.jspecify.annotations.Nullable;

/**
 * Executes outbound {@link HttpRequest}s with optional {@link RetryPolicy}, {@link CircuitBreaker},
 * and {@link Bulkhead} resilience layering.
 */
final class ResilientHttpExecutor {

  private ResilientHttpExecutor() {}

  static HttpResponse<byte[]> execute(
      HttpClient jdkClient,
      HttpRequest request,
      HttpMethod method,
      @Nullable RetryPolicy retryPolicy,
      @Nullable CircuitBreaker circuitBreaker,
      @Nullable Bulkhead bulkhead) {
    RetryPolicy effectiveRetry = retryPolicy != null ? retryPolicy : RetryPolicy.none();
    int maxAttempts = effectiveRetry.isMethodRetryable(method) ? effectiveRetry.maxAttempts() : 1;
    int attempt = 1;
    while (true) {
      try {
        HttpResponse<byte[]> response =
            executeSingleAttempt(jdkClient, request, circuitBreaker, bulkhead);
        if (shouldRetryResponse(attempt, maxAttempts, effectiveRetry, response.statusCode())) {
          Duration retryAfter =
              RetryPolicy.parseRetryAfter(
                  response.headers().firstValue(HttpHeaderNames.RETRY_AFTER));
          sleepBackoff(
              effectiveRetry.computeDelay(
                  attempt, retryAfter, ThreadLocalRandom.current()::nextDouble));
          attempt++;
          continue;
        }
        return response;
      } catch (CircuitOpenException | BulkheadFullException ex) {
        throw ex;
      } catch (HttpClientException ex) {
        if (shouldRetryError(attempt, maxAttempts, effectiveRetry)) {
          sleepBackoff(
              effectiveRetry.computeDelay(attempt, null, ThreadLocalRandom.current()::nextDouble));
          attempt++;
          continue;
        }
        throw ex;
      }
    }
  }

  private static boolean shouldRetryResponse(
      int attempt, int maxAttempts, RetryPolicy retryPolicy, int status) {
    return attempt < maxAttempts && retryPolicy.shouldRetryStatus(status);
  }

  private static boolean shouldRetryError(int attempt, int maxAttempts, RetryPolicy retryPolicy) {
    return attempt < maxAttempts
        && retryPolicy.retryOnNetworkErrors()
        && !Thread.currentThread().isInterrupted();
  }

  private static HttpResponse<byte[]> executeSingleAttempt(
      HttpClient jdkClient,
      HttpRequest request,
      @Nullable CircuitBreaker circuitBreaker,
      @Nullable Bulkhead bulkhead) {
    if (circuitBreaker != null) {
      circuitBreaker.beforeCall();
    }
    try {
      HttpResponse<byte[]> response =
          bulkhead != null
              ? bulkhead.execute(() -> sendRaw(jdkClient, request))
              : sendRaw(jdkClient, request);
      if (circuitBreaker != null) {
        recordOutcome(circuitBreaker, response.statusCode());
      }
      return response;
    } catch (BulkheadFullException ex) {
      throw ex;
    } catch (RuntimeException ex) {
      if (circuitBreaker != null) {
        circuitBreaker.recordFailure();
      }
      throw ex;
    }
  }

  private static void recordOutcome(CircuitBreaker circuitBreaker, int status) {
    if (status >= 500 || status == 429) {
      circuitBreaker.recordFailure();
    } else {
      circuitBreaker.recordSuccess();
    }
  }

  private static HttpResponse<byte[]> sendRaw(HttpClient jdkClient, HttpRequest request) {
    try {
      return jdkClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new HttpClientException("HTTP request interrupted: " + e.getMessage(), e);
    } catch (IOException | IllegalArgumentException e) {
      throw new HttpClientException("HTTP request failed: " + e.getMessage(), e);
    }
  }

  private static void sleepBackoff(Duration delay) {
    if (delay.isZero() || delay.isNegative()) {
      return;
    }
    try {
      Thread.sleep(delay);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new HttpClientException("HTTP retry backoff interrupted: " + e.getMessage(), e);
    }
  }
}
