package io.kestrel.httpclient;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.ThreadLocalRandom;

import io.kestrel.HttpMethod;
import io.kestrel.concurrency.Bulkhead;
import io.kestrel.concurrency.BulkheadFullException;
import io.kestrel.http.HttpHeaderNames;

import org.jspecify.annotations.Nullable;

/**
 * Executes outbound {@link HttpRequest}s with optional {@link RetryPolicy}, {@link CircuitBreaker},
 * {@link Bulkhead}, bounded response reading, and cross-origin-safe redirect handling.
 */
final class ResilientHttpExecutor {

  private static final Set<String> SENSITIVE_REDIRECT_HEADERS =
      Set.of("authorization", "proxy-authorization", "cookie");
  private static final Set<String> RESTRICTED_HEADERS = Set.of("host", "content-length");
  private static final Set<String> GET_SWITCH_STRIPPED_HEADERS =
      Set.of("content-type", "content-encoding", "content-language", "content-location");

  private ResilientHttpExecutor() {}

  static HttpResponse<byte[]> execute(
      HttpClient jdkClient,
      HttpRequest request,
      HttpMethod method,
      @Nullable RetryPolicy retryPolicy,
      @Nullable Bulkhead bulkhead,
      HttpClientConfig config) {
    RetryPolicy effectiveRetry = retryPolicy != null ? retryPolicy : RetryPolicy.none();
    int maxAttempts = effectiveRetry.isMethodRetryable(method) ? effectiveRetry.maxAttempts() : 1;
    int attempt = 1;
    while (true) {
      try {
        HttpResponse<byte[]> response = executeWithRedirects(jdkClient, request, bulkhead, config);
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
      } catch (CircuitOpenException | BulkheadFullException | NonRetryableHttpClientException ex) {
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

  private static HttpResponse<byte[]> executeWithRedirects(
      HttpClient jdkClient,
      HttpRequest initialRequest,
      @Nullable Bulkhead bulkhead,
      HttpClientConfig config) {
    HttpRequest current = initialRequest;
    int hops = 0;
    while (true) {
      HttpResponse<byte[]> response =
          executeSingleAttempt(
              jdkClient, current, config.circuitBreaker(), bulkhead, config.maxResponseBodyBytes());
      if (!config.followRedirects() || !isRedirectStatus(response.statusCode())) {
        return response;
      }
      Optional<String> location = response.headers().firstValue("Location");
      if (location.isEmpty()) {
        return response;
      }
      hops++;
      if (hops > config.maxRedirects()) {
        throw new NonRetryableHttpClientException(
            "Exceeded maximum redirect hops (" + config.maxRedirects() + ")");
      }
      current = buildRedirectRequest(current, response.statusCode(), location.get());
    }
  }

  private static boolean isRedirectStatus(int status) {
    return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
  }

  private static HttpRequest buildRedirectRequest(
      HttpRequest current, int status, String rawLocation) {
    URI nextUri;
    try {
      nextUri = current.uri().resolve(rawLocation.trim());
    } catch (IllegalArgumentException e) {
      throw new NonRetryableHttpClientException("Invalid redirect Location URI: " + rawLocation, e);
    }
    String scheme = nextUri.getScheme();
    if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
      throw new NonRetryableHttpClientException("Unsupported redirect URI scheme: " + scheme);
    }
    boolean crossOrigin = !sameOrigin(current.uri(), nextUri);
    boolean switchToGet =
        (status == 303 && !"HEAD".equals(current.method()))
            || ((status == 301 || status == 302) && "POST".equals(current.method()));
    HttpRequest.Builder nextBuilder;
    try {
      nextBuilder = HttpRequest.newBuilder(nextUri);
    } catch (IllegalArgumentException e) {
      throw new NonRetryableHttpClientException("Invalid redirect Location URI: " + nextUri, e);
    }
    current.timeout().ifPresent(nextBuilder::timeout);
    copyHeadersForRedirect(current.headers(), nextBuilder, crossOrigin, switchToGet);
    if (switchToGet) {
      nextBuilder.GET();
    } else {
      nextBuilder.method(
          current.method(), current.bodyPublisher().orElseGet(HttpRequest.BodyPublishers::noBody));
    }
    return nextBuilder.build();
  }

  private static void copyHeadersForRedirect(
      HttpHeaders headers, HttpRequest.Builder builder, boolean crossOrigin, boolean switchToGet) {
    for (Map.Entry<String, List<String>> entry : headers.map().entrySet()) {
      String lower = entry.getKey().toLowerCase(Locale.ROOT);
      if (RESTRICTED_HEADERS.contains(lower)
          || (crossOrigin && SENSITIVE_REDIRECT_HEADERS.contains(lower))
          || (switchToGet && GET_SWITCH_STRIPPED_HEADERS.contains(lower))) {
        continue;
      }
      for (String value : entry.getValue()) {
        builder.header(entry.getKey(), value);
      }
    }
  }

  private static boolean sameOrigin(URI a, URI b) {
    return Objects.equals(lower(a.getScheme()), lower(b.getScheme()))
        && Objects.equals(lower(a.getHost()), lower(b.getHost()))
        && effectivePort(a) == effectivePort(b);
  }

  private static @Nullable String lower(@Nullable String s) {
    return s == null ? null : s.toLowerCase(Locale.ROOT);
  }

  private static int effectivePort(URI uri) {
    int port = uri.getPort();
    if (port != -1) {
      return port;
    }
    return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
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
      @Nullable Bulkhead bulkhead,
      int maxResponseBodyBytes) {
    if (bulkhead != null) {
      return bulkhead.execute(
          () -> invokeWithCircuitBreaker(jdkClient, request, circuitBreaker, maxResponseBodyBytes));
    }
    return invokeWithCircuitBreaker(jdkClient, request, circuitBreaker, maxResponseBodyBytes);
  }

  private static HttpResponse<byte[]> invokeWithCircuitBreaker(
      HttpClient jdkClient,
      HttpRequest request,
      @Nullable CircuitBreaker circuitBreaker,
      int maxResponseBodyBytes) {
    long generation = circuitBreaker != null ? circuitBreaker.beforeCall() : -1L;
    try {
      HttpResponse<byte[]> response = sendRaw(jdkClient, request, maxResponseBodyBytes);
      if (circuitBreaker != null) {
        recordOutcome(circuitBreaker, generation, response.statusCode());
      }
      return response;
    } catch (RuntimeException ex) {
      if (circuitBreaker != null) {
        circuitBreaker.recordFailure(generation);
      }
      throw ex;
    } catch (Error err) {
      if (circuitBreaker != null) {
        circuitBreaker.releaseHalfOpenPermit(generation);
      }
      throw err;
    }
  }

  private static void recordOutcome(CircuitBreaker circuitBreaker, long generation, int status) {
    if (status >= 500 || status == 429) {
      circuitBreaker.recordFailure(generation);
    } else {
      circuitBreaker.recordSuccess(generation);
    }
  }

  private static HttpResponse<byte[]> sendRaw(
      HttpClient jdkClient, HttpRequest request, int maxResponseBodyBytes) {
    try {
      return jdkClient.send(request, info -> new BoundedByteArraySubscriber(maxResponseBodyBytes));
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new NonRetryableHttpClientException("HTTP request interrupted: " + e.getMessage(), e);
    } catch (IOException e) {
      NonRetryableHttpClientException nonRetryable = unwrapNonRetryable(e);
      if (nonRetryable != null) {
        throw nonRetryable;
      }
      throw new HttpClientException("HTTP request failed: " + e.getMessage(), e);
    }
  }

  private static @Nullable NonRetryableHttpClientException unwrapNonRetryable(Throwable error) {
    Throwable cursor = error;
    while (cursor != null) {
      if (cursor instanceof NonRetryableHttpClientException nonRetryable) {
        return nonRetryable;
      }
      cursor = cursor.getCause();
    }
    return null;
  }

  private static void sleepBackoff(Duration delay) {
    if (delay.isZero() || delay.isNegative()) {
      return;
    }
    try {
      Thread.sleep(delay);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new NonRetryableHttpClientException(
          "HTTP retry backoff interrupted: " + e.getMessage(), e);
    }
  }

  private static final class NonRetryableHttpClientException extends HttpClientException {

    NonRetryableHttpClientException(String message) {
      super(message);
    }

    NonRetryableHttpClientException(String message, Throwable cause) {
      super(message, cause);
    }
  }

  private static final class BoundedByteArraySubscriber
      implements HttpResponse.BodySubscriber<byte[]> {

    private final int maxBytes;
    private final ByteArrayOutputStream out = new ByteArrayOutputStream(256);
    private final CompletableFuture<byte[]> result = new CompletableFuture<>();
    private Flow.@Nullable Subscription subscription;
    private int total;
    private boolean done;

    BoundedByteArraySubscriber(int maxBytes) {
      this.maxBytes = maxBytes;
    }

    @Override
    public CompletionStage<byte[]> getBody() {
      return result;
    }

    @Override
    public void onSubscribe(Flow.Subscription subscription) {
      this.subscription = subscription;
      subscription.request(Long.MAX_VALUE);
    }

    @Override
    public void onNext(List<ByteBuffer> items) {
      if (done) {
        return;
      }
      for (ByteBuffer buf : items) {
        int remaining = buf.remaining();
        if (remaining > maxBytes - total) {
          done = true;
          if (subscription != null) {
            subscription.cancel();
          }
          result.completeExceptionally(
              new NonRetryableHttpClientException(
                  "HTTP response body exceeds maximum size of " + maxBytes + " bytes"));
          return;
        }
        byte[] chunk = new byte[remaining];
        buf.get(chunk);
        out.writeBytes(chunk);
        total += remaining;
      }
    }

    @Override
    public void onError(Throwable throwable) {
      if (!done) {
        done = true;
        result.completeExceptionally(throwable);
      }
    }

    @Override
    public void onComplete() {
      if (!done) {
        done = true;
        result.complete(out.toByteArray());
      }
    }
  }
}
