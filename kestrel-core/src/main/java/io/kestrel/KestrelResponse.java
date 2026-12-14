package io.kestrel;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;
import java.util.function.Consumer;

import io.kestrel.exception.MediaMappingException;
import io.kestrel.http.CacheControl;
import io.kestrel.http.Etag;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.http.SseEmitter;
import io.kestrel.media.MediaWriter;

import org.jspecify.annotations.Nullable;

/**
 * Represents an outgoing Kestrel HTTP response.
 *
 * <p>This will act as a thin wrapper around the underlying Helidon response.
 */
public interface KestrelResponse {

  /**
   * Returns the HTTP status code currently set on this response (defaults to {@code 200}).
   *
   * @return The current HTTP status code.
   */
  default int statusCode() {
    return 200;
  }

  /**
   * Sets the HTTP status code for the response.
   *
   * @param code The status code.
   * @return This response instance for chaining.
   */
  KestrelResponse status(int code);

  /**
   * Adds a header to the response.
   *
   * @param name The name of the header.
   * @param value The value of the header.
   * @return This response instance for chaining.
   */
  KestrelResponse header(String name, String value);

  /**
   * Gets the raw output stream for the response.
   *
   * <p>This provides a direct "escape hatch" for advanced use cases (like streaming large files or
   * AOT-optimized serialization) where framework-managed buffering is not desired.
   *
   * @return The raw {@link OutputStream} for the response.
   */
  OutputStream outputStream();

  /** Sends an empty response body using the currently configured status code and headers. */
  void send();

  /**
   * Sends a string as the response body with a `Content-Type` of `text/plain`. If the status has
   * not been set, it will default to 200 (OK).
   *
   * @param body The string to send.
   */
  void send(String body);

  /**
   * Sends a raw byte-array response body with an exact {@code Content-Length}. If the status has
   * not been set, it defaults to 200 (OK).
   *
   * @param body The byte array to send.
   */
  default void send(byte[] body) {
    Objects.requireNonNull(body, "body must not be null");
    send(body, 0, body.length);
  }

  /**
   * Sends a slice of a byte-array response body with an exact {@code Content-Length}. If the status
   * has not been set, it defaults to 200 (OK).
   *
   * @param body The byte array containing the response payload.
   * @param offset Starting index in {@code body}.
   * @param length Number of bytes to send.
   */
  default void send(byte[] body, int offset, int length) {
    Objects.requireNonNull(body, "body must not be null");
    Objects.checkFromIndexSize(offset, length, body.length);
    if (length == 0) {
      send();
      return;
    }
    try (OutputStream out = outputStream()) {
      out.write(body, offset, length);
    } catch (IOException e) {
      throw MediaMappingException.serverWrite("Failed to write response body", e);
    }
  }

  /**
   * Serializes a body object using an explicit zero-reflection {@link MediaWriter} and sends it as
   * the response body. Sets the {@code Content-Type} header from {@link MediaWriter#contentType()}
   * when present. If the status has not been set, it defaults to 200 (OK).
   *
   * @param body The body value to serialize and send.
   * @param writer The writer used to serialize the body.
   * @param <T> The body type.
   */
  <T> void send(T body, MediaWriter<T> writer);

  /** Sends an empty response with a 200 (OK) status. */
  default void ok() {
    status(200);
    send();
  }

  /**
   * Sends a string response body with a 200 (OK) status.
   *
   * @param body The string body to send.
   */
  default void ok(String body) {
    status(200);
    send(body);
  }

  /**
   * Serializes a body object using an explicit {@link MediaWriter} and sends it with a 200 (OK)
   * status.
   *
   * @param body The body value to serialize.
   * @param writer The writer used to serialize the body.
   * @param <T> The body type.
   */
  default <T> void ok(T body, MediaWriter<T> writer) {
    status(200);
    send(body, writer);
  }

  /**
   * Sends an empty response with a 201 (Created) status and a Location header.
   *
   * @param location The value of the Location header.
   */
  default void created(String location) {
    status(201);
    header(HttpHeaderNames.LOCATION, location);
    send();
  }

  /**
   * Serializes a body object using an explicit {@link MediaWriter} and sends it with a 201
   * (Created) status.
   *
   * @param body The body value to serialize.
   * @param writer The writer used to serialize the body.
   * @param <T> The body type.
   */
  default <T> void created(T body, MediaWriter<T> writer) {
    status(201);
    send(body, writer);
  }

  /**
   * Serializes a body object using an explicit {@link MediaWriter} and sends it with a 201
   * (Created) status and a Location header.
   *
   * @param body The body value to serialize.
   * @param writer The writer used to serialize the body.
   * @param location The value of the Location header.
   * @param <T> The body type.
   */
  default <T> void created(T body, MediaWriter<T> writer, String location) {
    header(HttpHeaderNames.LOCATION, location);
    created(body, writer);
  }

  /** Sends an empty response with a 204 (No Content) status. */
  default void noContent() {
    status(204);
    send();
  }

  /** Sends an empty response with a 404 (Not Found) status. */
  default void notFound() {
    status(404);
    send();
  }

  /**
   * Sends a string response body with a 404 (Not Found) status.
   *
   * @param body The string body to send.
   */
  default void notFound(String body) {
    status(404);
    send(body);
  }

  /**
   * Serializes a body object using an explicit {@link MediaWriter} and sends it with a 404 (Not
   * Found) status.
   *
   * @param body The body value to serialize.
   * @param writer The writer used to serialize the body.
   * @param <T> The body type.
   */
  default <T> void notFound(T body, MediaWriter<T> writer) {
    status(404);
    send(body, writer);
  }

  /**
   * Sends a string response body with a 400 (Bad Request) status.
   *
   * @param body The string body to send.
   */
  default void badRequest(String body) {
    status(400);
    send(body);
  }

  /**
   * Serializes a body object using an explicit {@link MediaWriter} and sends it with a 400 (Bad
   * Request) status.
   *
   * @param body The body value to serialize.
   * @param writer The writer used to serialize the body.
   * @param <T> The body type.
   */
  default <T> void badRequest(T body, MediaWriter<T> writer) {
    status(400);
    send(body, writer);
  }

  /**
   * Sends an RFC 9457 {@link ProblemDetail} response with its {@link ProblemDetail#status()} and
   * {@code application/problem+json} content type.
   *
   * @param problem The problem detail payload to send.
   */
  default void problem(ProblemDetail problem) {
    Objects.requireNonNull(problem, "problem must not be null");
    status(problem.status());
    send(problem, ProblemDetail.codec());
  }

  /**
   * Streams Server-Sent Events ({@code text/event-stream; charset=utf-8}) using an {@link
   * SseEmitter} and closes the stream when {@code handler} completes.
   *
   * @param handler SSE stream callback.
   */
  default void sse(Consumer<SseEmitter> handler) {
    Objects.requireNonNull(handler, "handler must not be null");
    status(200);
    header(HttpHeaderNames.CONTENT_TYPE, MimeTypes.TEXT_EVENT_STREAM + "; charset=utf-8");
    header(HttpHeaderNames.CACHE_CONTROL, "no-cache");
    try (SseEmitter emitter = SseEmitter.of(outputStream())) {
      handler.accept(emitter);
    }
  }

  /**
   * Sets the {@code Cache-Control} response header.
   *
   * @param cacheControl Cache-Control policy.
   * @return This response instance for chaining.
   */
  default KestrelResponse cacheControl(CacheControl cacheControl) {
    Objects.requireNonNull(cacheControl, "cacheControl must not be null");
    return header(HttpHeaderNames.CACHE_CONTROL, cacheControl.toHeaderValue());
  }

  /**
   * Sets the {@code ETag} response header.
   *
   * @param etag Entity tag.
   * @return This response instance for chaining.
   */
  default KestrelResponse etag(Etag etag) {
    Objects.requireNonNull(etag, "etag must not be null");
    return header(HttpHeaderNames.ETAG, etag.value());
  }

  /**
   * Sends a {@code 304 Not Modified} response with the given {@link Etag} and no body.
   *
   * @param etag Entity tag.
   */
  default void notModified(Etag etag) {
    notModified(etag, null);
  }

  /**
   * Sends a {@code 304 Not Modified} response with the given {@link Etag}, optional {@link
   * CacheControl}, and no body.
   *
   * @param etag Entity tag.
   * @param cacheControl Optional Cache-Control policy.
   */
  default void notModified(Etag etag, @Nullable CacheControl cacheControl) {
    Objects.requireNonNull(etag, "etag must not be null");
    status(304);
    header(HttpHeaderNames.ETAG, etag.value());
    if (cacheControl != null) {
      header(HttpHeaderNames.CACHE_CONTROL, cacheControl.toHeaderValue());
    }
    send();
  }
}
