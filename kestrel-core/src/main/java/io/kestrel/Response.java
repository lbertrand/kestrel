package io.kestrel;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import io.kestrel.http.CacheControl;
import io.kestrel.http.Etag;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaWriter;

import org.jspecify.annotations.Nullable;

/**
 * Immutable representation of an HTTP response returned from return-style handlers.
 *
 * @param <T> The response body type.
 */
public final class Response<T> {

  private static final Response<Object> OK_EMPTY = new Response<>(200, Map.of(), null, null);
  private static final Response<Object> ACCEPTED_EMPTY = new Response<>(202, Map.of(), null, null);
  private static final Response<Object> NO_CONTENT = new Response<>(204, Map.of(), null, null);
  private static final Response<Object> NOT_FOUND_EMPTY = new Response<>(404, Map.of(), null, null);

  private final int status;
  private final Map<String, String> headers;
  private final @Nullable T body;
  private final @Nullable MediaWriter<T> writer;

  private Response(
      int status, Map<String, String> headers, @Nullable T body, @Nullable MediaWriter<T> writer) {
    this.status = status;
    this.headers =
        headers.isEmpty() ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(headers));
    this.body = body;
    this.writer = writer;
  }

  /**
   * Creates an empty 200 (OK) response.
   *
   * @param <T> The body type.
   * @return A 200 (OK) response with no body.
   */
  @SuppressWarnings("unchecked")
  public static <T> Response<T> ok() {
    return (Response<T>) OK_EMPTY;
  }

  /**
   * Creates a 200 (OK) response wrapping the given body without an explicit writer (intended for
   * plain strings or compile-time AOT serialization).
   *
   * @param body The response body.
   * @param <T> The body type.
   * @return A 200 (OK) response.
   */
  public static <T> Response<T> ok(T body) {
    return new Response<>(200, Map.of(), body, null);
  }

  /**
   * Creates a 200 (OK) response serialized with an explicit zero-reflection {@link MediaWriter}.
   *
   * @param body The response body.
   * @param writer The writer used to serialize the body.
   * @param <T> The body type.
   * @return A 200 (OK) response.
   */
  public static <T> Response<T> ok(T body, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    return new Response<>(200, Map.of(), body, writer);
  }

  /**
   * Creates a 201 (Created) response wrapping the given body without an explicit writer.
   *
   * @param body The response body.
   * @param <T> The body type.
   * @return A 201 (Created) response.
   */
  public static <T> Response<T> created(T body) {
    return new Response<>(201, Map.of(), body, null);
  }

  /**
   * Creates a 201 (Created) response serialized with an explicit {@link MediaWriter}.
   *
   * @param body The response body.
   * @param writer The writer used to serialize the body.
   * @param <T> The body type.
   * @return A 201 (Created) response.
   */
  public static <T> Response<T> created(T body, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    return new Response<>(201, Map.of(), body, writer);
  }

  /**
   * Creates a 201 (Created) response with a serialized body and {@code Location} header.
   *
   * @param body The response body.
   * @param writer The writer used to serialize the body.
   * @param location The value of the {@code Location} header.
   * @param <T> The body type.
   * @return A 201 (Created) response.
   */
  public static <T> Response<T> created(T body, MediaWriter<T> writer, String location) {
    Objects.requireNonNull(writer, "writer must not be null");
    Objects.requireNonNull(location, "location must not be null");
    return new Response<>(201, Map.of(HttpHeaderNames.LOCATION, location), body, writer);
  }

  /**
   * Creates an empty 202 (Accepted) response.
   *
   * @param <T> The body type.
   * @return A 202 (Accepted) response.
   */
  @SuppressWarnings("unchecked")
  public static <T> Response<T> accepted() {
    return (Response<T>) ACCEPTED_EMPTY;
  }

  /**
   * Creates a 202 (Accepted) response wrapping the given body without an explicit writer.
   *
   * @param body The response body.
   * @param <T> The body type.
   * @return A 202 (Accepted) response.
   */
  public static <T> Response<T> accepted(T body) {
    return new Response<>(202, Map.of(), body, null);
  }

  /**
   * Creates a 202 (Accepted) response serialized with an explicit {@link MediaWriter}.
   *
   * @param body The response body.
   * @param writer The writer used to serialize the body.
   * @param <T> The body type.
   * @return A 202 (Accepted) response.
   */
  public static <T> Response<T> accepted(T body, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    return new Response<>(202, Map.of(), body, writer);
  }

  /**
   * Creates an empty 204 (No Content) response.
   *
   * @param <T> The body type.
   * @return A 204 (No Content) response.
   */
  @SuppressWarnings("unchecked")
  public static <T> Response<T> noContent() {
    return (Response<T>) NO_CONTENT;
  }

  /**
   * Creates a 400 (Bad Request) response wrapping the given body without an explicit writer.
   *
   * @param body The response body.
   * @param <T> The body type.
   * @return A 400 (Bad Request) response.
   */
  public static <T> Response<T> badRequest(T body) {
    return new Response<>(400, Map.of(), body, null);
  }

  /**
   * Creates a 400 (Bad Request) response serialized with an explicit {@link MediaWriter}.
   *
   * @param body The response body.
   * @param writer The writer used to serialize the body.
   * @param <T> The body type.
   * @return A 400 (Bad Request) response.
   */
  public static <T> Response<T> badRequest(T body, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    return new Response<>(400, Map.of(), body, writer);
  }

  /**
   * Creates an empty 404 (Not Found) response.
   *
   * @param <T> The body type.
   * @return A 404 (Not Found) response.
   */
  @SuppressWarnings("unchecked")
  public static <T> Response<T> notFound() {
    return (Response<T>) NOT_FOUND_EMPTY;
  }

  /**
   * Creates a 404 (Not Found) response wrapping the given body without an explicit writer.
   *
   * @param body The response body.
   * @param <T> The body type.
   * @return A 404 (Not Found) response.
   */
  public static <T> Response<T> notFound(T body) {
    return new Response<>(404, Map.of(), body, null);
  }

  /**
   * Creates a 404 (Not Found) response serialized with an explicit {@link MediaWriter}.
   *
   * @param body The response body.
   * @param writer The writer used to serialize the body.
   * @param <T> The body type.
   * @return A 404 (Not Found) response.
   */
  public static <T> Response<T> notFound(T body, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    return new Response<>(404, Map.of(), body, writer);
  }

  /**
   * Creates an RFC 9457 {@link ProblemDetail} response using {@link ProblemDetail#status()} and the
   * zero-reflection {@link ProblemDetail#codec()} ({@code application/problem+json}).
   *
   * @param problem The problem detail payload.
   * @return An immutable {@link Response}.
   */
  public static Response<ProblemDetail> problem(ProblemDetail problem) {
    Objects.requireNonNull(problem, "problem must not be null");
    return new Response<>(problem.status(), Map.of(), problem, ProblemDetail.codec());
  }

  /**
   * Creates an empty {@code 304 (Not Modified)} response with the given {@link Etag}.
   *
   * @param etag Entity tag.
   * @param <T> Phantom body type.
   * @return An immutable {@code 304 Not Modified} response.
   */
  public static <T> Response<T> notModified(Etag etag) {
    return notModified(etag, null);
  }

  /**
   * Creates an empty {@code 304 (Not Modified)} response with the given {@link Etag} and optional
   * {@link CacheControl}.
   *
   * @param etag Entity tag.
   * @param cacheControl Optional Cache-Control policy.
   * @param <T> Phantom body type.
   * @return An immutable {@code 304 Not Modified} response.
   */
  public static <T> Response<T> notModified(Etag etag, @Nullable CacheControl cacheControl) {
    Objects.requireNonNull(etag, "etag must not be null");
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put(HttpHeaderNames.ETAG, etag.value());
    if (cacheControl != null) {
      headers.put(HttpHeaderNames.CACHE_CONTROL, cacheControl.toHeaderValue());
    }
    return new Response<>(304, headers, null, null);
  }

  /**
   * Returns a new {@link Response} with the given header added or replaced.
   *
   * @param name The header name.
   * @param value The header value.
   * @return A new immutable {@link Response} containing the header.
   */
  public Response<T> header(String name, String value) {
    Objects.requireNonNull(name, "header name must not be null");
    Objects.requireNonNull(value, "header value must not be null");
    Map<String, String> updated = new LinkedHashMap<>(this.headers);
    updated.put(name, value);
    return new Response<>(this.status, updated, this.body, this.writer);
  }

  /**
   * Starts building a response with the given HTTP status code.
   *
   * @param status The HTTP status code.
   * @return A new response builder.
   */
  public static Builder status(int status) {
    return new Builder(status);
  }

  /**
   * Returns the HTTP status code.
   *
   * @return The HTTP status code.
   */
  public int status() {
    return this.status;
  }

  /**
   * Returns an unmodifiable insertion-ordered map of response headers.
   *
   * @return The response headers.
   */
  public Map<String, String> headers() {
    return this.headers;
  }

  /**
   * Returns the response body, or {@code null} when no body is set.
   *
   * @return The response body or {@code null}.
   */
  public @Nullable T body() {
    return this.body;
  }

  /**
   * Returns the explicit {@link MediaWriter} associated with this response, or {@code null}.
   *
   * @return The explicit writer or {@code null}.
   */
  public @Nullable MediaWriter<T> writer() {
    return this.writer;
  }

  /** Fluent builder for constructing an immutable {@link Response}. */
  public static final class Builder {

    private final int status;
    private final Map<String, String> headers = new LinkedHashMap<>();

    private Builder(int status) {
      this.status = status;
    }

    /**
     * Adds or replaces a response header.
     *
     * @param name The header name.
     * @param value The header value.
     * @return This builder instance.
     */
    public Builder header(String name, String value) {
      Objects.requireNonNull(name, "header name must not be null");
      Objects.requireNonNull(value, "header value must not be null");
      this.headers.put(name, value);
      return this;
    }

    /** Sets the {@code Cache-Control} response header. */
    public Builder cacheControl(CacheControl cacheControl) {
      Objects.requireNonNull(cacheControl, "cacheControl must not be null");
      this.headers.put(HttpHeaderNames.CACHE_CONTROL, cacheControl.toHeaderValue());
      return this;
    }

    /** Sets the {@code ETag} response header. */
    public Builder etag(Etag etag) {
      Objects.requireNonNull(etag, "etag must not be null");
      this.headers.put(HttpHeaderNames.ETAG, etag.value());
      return this;
    }

    /**
     * Completes the response with the given body and no explicit writer.
     *
     * @param body The response body.
     * @param <T> The body type.
     * @return An immutable {@link Response}.
     */
    public <T> Response<T> body(T body) {
      return new Response<>(this.status, this.headers, body, null);
    }

    /**
     * Completes the response with the given body and explicit zero-reflection {@link MediaWriter}.
     *
     * @param body The response body.
     * @param writer The writer used to serialize the body.
     * @param <T> The body type.
     * @return An immutable {@link Response}.
     */
    public <T> Response<T> body(T body, MediaWriter<T> writer) {
      Objects.requireNonNull(writer, "writer must not be null");
      return new Response<>(this.status, this.headers, body, writer);
    }

    /**
     * Completes the response with no body.
     *
     * @param <T> The phantom body type.
     * @return An immutable empty {@link Response}.
     */
    public <T> Response<T> build() {
      return new Response<>(this.status, this.headers, null, null);
    }
  }
}
