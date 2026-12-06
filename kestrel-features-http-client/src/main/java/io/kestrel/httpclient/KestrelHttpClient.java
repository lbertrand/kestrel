package io.kestrel.httpclient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import io.kestrel.Config;
import io.kestrel.HttpMethod;
import io.kestrel.LifecycleComponent;

import org.jspecify.annotations.Nullable;

/**
 * Virtual-thread-friendly, zero-reflection outbound HTTP client facade wrapping {@link
 * java.net.http.HttpClient}.
 */
public final class KestrelHttpClient implements LifecycleComponent, AutoCloseable {

  private final HttpClientConfig config;
  private final ExecutorService executor;
  private final HttpClient jdkClient;
  private final AtomicBoolean closed = new AtomicBoolean();

  private KestrelHttpClient(HttpClientConfig config) {
    this.config = Objects.requireNonNull(config, "config must not be null");
    this.executor = Executors.newVirtualThreadPerTaskExecutor();
    this.jdkClient =
        HttpClient.newBuilder()
            .executor(executor)
            .connectTimeout(config.connectTimeout())
            .followRedirects(
                config.followRedirects() ? HttpClient.Redirect.NORMAL : HttpClient.Redirect.NEVER)
            .build();
  }

  /**
   * Returns a new {@link HttpClientConfig.Builder} (pair with {@link #create(HttpClientConfig)}).
   */
  public static HttpClientConfig.Builder builder() {
    return HttpClientConfig.builder();
  }

  /** Creates a client with default configuration. */
  public static KestrelHttpClient create() {
    return new KestrelHttpClient(HttpClientConfig.builder().build());
  }

  /** Creates a client using the supplied {@link HttpClientConfig}. */
  public static KestrelHttpClient create(HttpClientConfig config) {
    return new KestrelHttpClient(config);
  }

  /** Creates a client bound from {@link Config} under {@code prefix}. */
  public static KestrelHttpClient fromConfig(Config config, String prefix) {
    return new KestrelHttpClient(HttpClientConfig.fromConfig(config, prefix));
  }

  /** Starts building a GET request. */
  public HttpClientRequest get(String pathOrUrl) {
    return request(HttpMethod.GET, pathOrUrl);
  }

  /** Starts building a POST request. */
  public HttpClientRequest post(String pathOrUrl) {
    return request(HttpMethod.POST, pathOrUrl);
  }

  /** Starts building a PUT request. */
  public HttpClientRequest put(String pathOrUrl) {
    return request(HttpMethod.PUT, pathOrUrl);
  }

  /** Starts building a DELETE request. */
  public HttpClientRequest delete(String pathOrUrl) {
    return request(HttpMethod.DELETE, pathOrUrl);
  }

  /** Starts building a PATCH request. */
  public HttpClientRequest patch(String pathOrUrl) {
    return request(HttpMethod.PATCH, pathOrUrl);
  }

  /** Starts building a request for {@code method} and {@code pathOrUrl}. */
  public HttpClientRequest request(HttpMethod method, String pathOrUrl) {
    Objects.requireNonNull(method, "method must not be null");
    if (isClosed()) {
      throw new IllegalStateException("KestrelHttpClient is closed");
    }
    return new HttpClientRequest(jdkClient, config, method, pathOrUrl);
  }

  /** Returns the immutable {@link HttpClientConfig}. */
  public HttpClientConfig config() {
    return config;
  }

  /** Returns the configured base URL, or {@code null} if none. */
  public @Nullable String baseUrl() {
    return config.baseUrl();
  }

  /** Returns whether this client has been closed. */
  public boolean isClosed() {
    return closed.get();
  }

  @Override
  public void start() {
    if (closed.get()) {
      throw new IllegalStateException("KestrelHttpClient is already closed");
    }
  }

  @Override
  public void stop(Duration timeout) {
    Objects.requireNonNull(timeout, "timeout must not be null");
    if (!closed.compareAndSet(false, true)) {
      return;
    }
    try {
      jdkClient.shutdown();
      if (!timeout.isZero() && !timeout.isNegative()) {
        try {
          if (!jdkClient.awaitTermination(timeout)) {
            jdkClient.shutdownNow();
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
          jdkClient.shutdownNow();
        }
      } else {
        jdkClient.shutdownNow();
      }
    } finally {
      executor.close();
    }
  }

  @Override
  public void close() {
    stop(Duration.ofSeconds(5));
  }
}
