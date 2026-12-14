package io.kestrel.http;

import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;

import io.kestrel.KestrelResponse;
import io.kestrel.MimeTypes;
import io.kestrel.ProblemDetail;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.exception.PayloadTooLargeException;
import io.kestrel.media.MediaWriter;

import org.jspecify.annotations.Nullable;

/**
 * Public {@link KestrelResponse} decorator that captures outgoing status, multi-value
 * case-insensitive headers, and body bytes for filters (such as compression, conditional GET, and
 * idempotency), with optional pass-through streaming and bounded body capture.
 */
public final class CapturingResponse implements KestrelResponse {

  private final @Nullable KestrelResponse delegate;
  private final @Nullable BiPredicate<String, String> passThroughPredicate;
  private final int maxBodyBytes;
  private final Map<String, List<String>> headersByLowerName = new LinkedHashMap<>();
  private final Map<String, String> canonicalHeaderNames = new LinkedHashMap<>();
  private final ExposedByteArrayOutputStream buffer = new ExposedByteArrayOutputStream();
  private int statusCode = 200;
  private boolean passThrough;
  private @Nullable OutputStream spilledOut;

  private CapturingResponse(
      @Nullable KestrelResponse delegate,
      @Nullable BiPredicate<String, String> passThroughPredicate,
      int maxBodyBytes) {
    this.delegate = delegate;
    this.passThroughPredicate = passThroughPredicate;
    this.maxBodyBytes = maxBodyBytes;
  }

  /** Creates a standalone buffering {@link CapturingResponse} without an immediate delegate. */
  public static CapturingResponse buffering() {
    return new CapturingResponse(null, null, Integer.MAX_VALUE);
  }

  /**
   * Creates a standalone buffering {@link CapturingResponse} rejecting captured bodies larger than
   * {@code maxBodyBytes} with {@link PayloadTooLargeException}.
   */
  public static CapturingResponse buffering(int maxBodyBytes) {
    if (maxBodyBytes <= 0) {
      throw new IllegalArgumentException("maxBodyBytes must be > 0");
    }
    return new CapturingResponse(null, null, maxBodyBytes);
  }

  /**
   * Creates a {@link CapturingResponse} wrapping {@code delegate} and automatically passing SSE
   * streams directly through.
   */
  public static CapturingResponse wrapping(KestrelResponse delegate) {
    return wrapping(delegate, Integer.MAX_VALUE);
  }

  /**
   * Creates a {@link CapturingResponse} wrapping {@code delegate} that switches to immediate
   * pass-through streaming once captured body bytes exceed {@code maxCaptureBytes}.
   */
  public static CapturingResponse wrapping(KestrelResponse delegate, int maxCaptureBytes) {
    Objects.requireNonNull(delegate, "delegate must not be null");
    if (maxCaptureBytes <= 0) {
      throw new IllegalArgumentException("maxCaptureBytes must be > 0");
    }
    return new CapturingResponse(delegate, null, maxCaptureBytes);
  }

  /**
   * Creates a {@link CapturingResponse} wrapping {@code delegate} that switches to immediate
   * pass-through when {@code passThroughOnHeader} matches a response header before body writes.
   */
  public static CapturingResponse wrapping(
      KestrelResponse delegate, BiPredicate<String, String> passThroughOnHeader) {
    return wrapping(delegate, passThroughOnHeader, Integer.MAX_VALUE);
  }

  /**
   * Creates a {@link CapturingResponse} wrapping {@code delegate} that switches to immediate
   * pass-through when {@code passThroughOnHeader} matches or captured bytes exceed {@code
   * maxCaptureBytes}.
   */
  public static CapturingResponse wrapping(
      KestrelResponse delegate,
      BiPredicate<String, String> passThroughOnHeader,
      int maxCaptureBytes) {
    Objects.requireNonNull(delegate, "delegate must not be null");
    Objects.requireNonNull(passThroughOnHeader, "passThroughOnHeader must not be null");
    if (maxCaptureBytes <= 0) {
      throw new IllegalArgumentException("maxCaptureBytes must be > 0");
    }
    return new CapturingResponse(delegate, passThroughOnHeader, maxCaptureBytes);
  }

  @Override
  public int statusCode() {
    return passThrough && delegate != null ? delegate.statusCode() : statusCode;
  }

  @Override
  public KestrelResponse status(int code) {
    this.statusCode = code;
    if (passThrough && delegate != null) {
      delegate.status(code);
    }
    return this;
  }

  @Override
  public KestrelResponse header(String name, String value) {
    Objects.requireNonNull(name, "name must not be null");
    Objects.requireNonNull(value, "value must not be null");
    if (passThrough && delegate != null) {
      delegate.header(name, value);
      return this;
    }
    addHeader(name, value);
    if (delegate != null && buffer.length() == 0 && shouldPassThrough(name, value)) {
      enablePassThrough();
    }
    return this;
  }

  @Override
  public OutputStream outputStream() {
    if (passThrough && delegate != null) {
      return delegate.outputStream();
    }
    return maxBodyBytes == Integer.MAX_VALUE ? buffer : new BoundedOutputStream();
  }

  @Override
  public void send() {
    if (passThrough && delegate != null) {
      delegate.send();
    }
  }

  @Override
  public void send(String body) {
    Objects.requireNonNull(body, "body must not be null");
    if (passThrough && delegate != null) {
      delegate.send(body);
      return;
    }
    if (delegate != null && buffer.length() == 0 && !hasHeader(HttpHeaderNames.CONTENT_TYPE)) {
      putHeaderIfAbsent(HttpHeaderNames.CONTENT_TYPE, MimeTypes.TEXT_PLAIN);
      if (shouldPassThrough(HttpHeaderNames.CONTENT_TYPE, MimeTypes.TEXT_PLAIN)) {
        enablePassThrough();
        delegate.send(body);
        return;
      }
    } else {
      putHeaderIfAbsent(HttpHeaderNames.CONTENT_TYPE, MimeTypes.TEXT_PLAIN);
    }
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    if (additionalExceedsLimit(bytes.length)) {
      if (delegate != null) {
        try (OutputStream out = spillToPassThrough()) {
          out.write(bytes);
        } catch (IOException e) {
          throw MediaMappingException.serverWrite("Failed to write response body", e);
        }
        return;
      }
      throw new PayloadTooLargeException(
          "Captured response body exceeds maximum size of " + maxBodyBytes + " bytes");
    }
    buffer.writeBytes(bytes);
  }

  @Override
  public void send(byte[] body, int offset, int length) {
    Objects.requireNonNull(body, "body must not be null");
    Objects.checkFromIndexSize(offset, length, body.length);
    if (passThrough && delegate != null) {
      delegate.send(body, offset, length);
      return;
    }
    if (length == 0) {
      send();
      return;
    }
    if (additionalExceedsLimit(length)) {
      if (delegate != null) {
        try (OutputStream out = spillToPassThrough()) {
          out.write(body, offset, length);
        } catch (IOException e) {
          throw MediaMappingException.serverWrite("Failed to write response body", e);
        }
        return;
      }
      throw new PayloadTooLargeException(
          "Captured response body exceeds maximum size of " + maxBodyBytes + " bytes");
    }
    buffer.write(body, offset, length);
  }

  @Override
  public <T> void send(T body, MediaWriter<T> writer) {
    Objects.requireNonNull(writer, "writer must not be null");
    if (passThrough && delegate != null) {
      delegate.send(body, writer);
      return;
    }
    String contentType = writer.contentType();
    if (contentType != null && !contentType.isBlank() && !hasHeader(HttpHeaderNames.CONTENT_TYPE)) {
      header(HttpHeaderNames.CONTENT_TYPE, contentType);
    }
    if (passThrough && delegate != null) {
      delegate.send(body, writer);
      return;
    }
    try (OutputStream out = outputStream()) {
      writer.write(body, out);
    } catch (IOException e) {
      throw MediaMappingException.serverWrite("Failed to write response body", e);
    }
  }

  @Override
  public void problem(ProblemDetail problem) {
    Objects.requireNonNull(problem, "problem must not be null");
    if (passThrough && delegate != null) {
      delegate.problem(problem);
      return;
    }
    buffer.reset();
    removeHeader(HttpHeaderNames.CONTENT_TYPE);
    removeHeader(HttpHeaderNames.CONTENT_LENGTH);
    removeHeader(HttpHeaderNames.CONTENT_ENCODING);
    status(problem.status());
    var codec = ProblemDetail.codec();
    String contentType = codec.contentType();
    if (contentType != null && !contentType.isBlank()) {
      header(HttpHeaderNames.CONTENT_TYPE, contentType);
    }
    codec.write(problem, buffer);
  }

  /** Returns whether this response switched to immediate pass-through streaming. */
  public boolean isPassThrough() {
    return passThrough;
  }

  /**
   * Returns the first captured header value for {@code name} (case-insensitive), or {@code null}.
   */
  public @Nullable String firstHeader(String name) {
    Objects.requireNonNull(name, "name must not be null");
    List<String> values = headersByLowerName.get(name.toLowerCase(Locale.ROOT));
    return values == null || values.isEmpty() ? null : values.getFirst();
  }

  /**
   * Returns an unmodifiable list of all captured header values for {@code name} (case-insensitive).
   */
  public List<String> headers(String name) {
    Objects.requireNonNull(name, "name must not be null");
    List<String> values = headersByLowerName.get(name.toLowerCase(Locale.ROOT));
    return values == null ? List.of() : Collections.unmodifiableList(values);
  }

  /** Returns whether a header with {@code name} (case-insensitive) has been captured. */
  public boolean hasHeader(String name) {
    Objects.requireNonNull(name, "name must not be null");
    List<String> values = headersByLowerName.get(name.toLowerCase(Locale.ROOT));
    return values != null && !values.isEmpty();
  }

  /** Removes all captured values for {@code name} (case-insensitive). */
  public void removeHeader(String name) {
    Objects.requireNonNull(name, "name must not be null");
    String key = name.toLowerCase(Locale.ROOT);
    headersByLowerName.remove(key);
    canonicalHeaderNames.remove(key);
  }

  /**
   * Returns a single-value map view of captured headers (for multi-value headers, the last value is
   * retained).
   */
  public Map<String, String> capturedHeaders() {
    Map<String, String> result = new LinkedHashMap<>();
    for (Map.Entry<String, List<String>> entry : headersByLowerName.entrySet()) {
      String canonical = canonicalHeaderNames.getOrDefault(entry.getKey(), entry.getKey());
      List<String> values = entry.getValue();
      if (!values.isEmpty()) {
        result.put(canonical, values.getLast());
      }
    }
    return Collections.unmodifiableMap(result);
  }

  /** Returns a copy of the captured response body bytes. */
  public byte[] capturedBody() {
    return buffer.toByteArray();
  }

  /** Returns the backing buffer array (valid up to {@link #capturedBodyLength()}). */
  byte[] rawBodyBuffer() {
    return buffer.rawBuffer();
  }

  /** Returns the number of captured body bytes currently in the buffer. */
  public int capturedBodyLength() {
    return buffer.length();
  }

  /** Flushes the captured status, multi-value headers, and body to {@code target}. */
  public void flushTo(KestrelResponse target) {
    flushRangeTo(target, buffer.rawBuffer(), 0, buffer.length());
  }

  /** Flushes the captured status and multi-value headers with {@code body} to {@code target}. */
  public void flushBytesTo(KestrelResponse target, byte[] body) {
    Objects.requireNonNull(body, "body must not be null");
    flushRangeTo(target, body, 0, body.length);
  }

  /** Flushes the captured status and all multi-value headers to {@code target}. */
  public void flushHeadersTo(KestrelResponse target) {
    Objects.requireNonNull(target, "target must not be null");
    target.status(statusCode);
    for (Map.Entry<String, List<String>> entry : headersByLowerName.entrySet()) {
      String canonical = canonicalHeaderNames.getOrDefault(entry.getKey(), entry.getKey());
      for (String value : entry.getValue()) {
        target.header(canonical, value);
      }
    }
  }

  /**
   * Flushes the captured status and multi-value headers with {@code body[offset..offset+length)} to
   * {@code target}.
   */
  public void flushRangeTo(KestrelResponse target, byte[] body, int offset, int length) {
    Objects.requireNonNull(body, "body must not be null");
    Objects.checkFromIndexSize(offset, length, body.length);
    flushHeadersTo(target);
    target.send(body, offset, length);
  }

  private void addHeader(String name, String value) {
    String key = name.toLowerCase(Locale.ROOT);
    canonicalHeaderNames.putIfAbsent(key, name);
    headersByLowerName.computeIfAbsent(key, ignored -> new ArrayList<>(1)).add(value);
  }

  private void putHeaderIfAbsent(String name, String value) {
    if (!hasHeader(name)) {
      addHeader(name, value);
    }
  }

  private boolean shouldPassThrough(String name, String value) {
    if (HttpHeaderNames.CONTENT_TYPE.equalsIgnoreCase(name)
        && value.toLowerCase(Locale.ROOT).startsWith(MimeTypes.TEXT_EVENT_STREAM)) {
      return true;
    }
    return passThroughPredicate != null && passThroughPredicate.test(name, value);
  }

  private void enablePassThrough() {
    if (delegate == null) {
      return;
    }
    passThrough = true;
    delegate.status(statusCode);
    for (Map.Entry<String, List<String>> entry : headersByLowerName.entrySet()) {
      String canonical = canonicalHeaderNames.getOrDefault(entry.getKey(), entry.getKey());
      for (String value : entry.getValue()) {
        delegate.header(canonical, value);
      }
    }
  }

  private boolean additionalExceedsLimit(int additionalBytes) {
    return additionalBytes > maxBodyBytes - buffer.length();
  }

  private OutputStream spillToPassThrough() throws IOException {
    if (spilledOut == null) {
      enablePassThrough();
      OutputStream out = Objects.requireNonNull(delegate).outputStream();
      if (buffer.length() > 0) {
        out.write(buffer.rawBuffer(), 0, buffer.length());
        buffer.reset();
      }
      spilledOut = out;
    }
    return spilledOut;
  }

  private void ensureWithinLimit(int additionalBytes) {
    if (additionalExceedsLimit(additionalBytes)) {
      throw new PayloadTooLargeException(
          "Captured response body exceeds maximum size of " + maxBodyBytes + " bytes");
    }
  }

  private final class BoundedOutputStream extends FilterOutputStream {

    private BoundedOutputStream() {
      super(buffer);
    }

    @Override
    public void write(int b) throws IOException {
      if (spilledOut != null) {
        spilledOut.write(b);
        return;
      }
      if (additionalExceedsLimit(1)) {
        if (delegate != null) {
          spillToPassThrough().write(b);
          return;
        }
        ensureWithinLimit(1);
      }
      buffer.write(b);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
      Objects.checkFromIndexSize(off, len, b.length);
      if (spilledOut != null) {
        spilledOut.write(b, off, len);
        return;
      }
      if (additionalExceedsLimit(len)) {
        if (delegate != null) {
          spillToPassThrough().write(b, off, len);
          return;
        }
        ensureWithinLimit(len);
      }
      buffer.write(b, off, len);
    }

    @Override
    public void flush() throws IOException {
      if (spilledOut != null) {
        spilledOut.flush();
      }
    }

    @Override
    public void close() throws IOException {
      if (spilledOut != null) {
        spilledOut.close();
      }
    }
  }
}
