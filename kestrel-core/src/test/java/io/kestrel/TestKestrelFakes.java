package io.kestrel;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.kestrel.media.MediaReader;
import io.kestrel.media.MediaWriter;

@org.jspecify.annotations.NullUnmarked
public final class TestKestrelFakes {

  private TestKestrelFakes() {}

  public static final class FakeRequest implements KestrelRequest {
    private String method = "GET";
    private String path = "/";
    private String uri = "/";
    private String body = "";
    private final Map<String, String> pathParams = new LinkedHashMap<>();
    private final Map<String, List<String>> queryParams = new LinkedHashMap<>();
    private final Map<String, List<String>> headers = new LinkedHashMap<>();
    private final Map<String, List<String>> cookies = new LinkedHashMap<>();

    public FakeRequest method(String method) {
      this.method = method;
      return this;
    }

    public FakeRequest path(String path) {
      this.path = path;
      return this;
    }

    public FakeRequest uri(String uri) {
      this.uri = uri;
      return this;
    }

    public FakeRequest body(String body) {
      this.body = body;
      return this;
    }

    public FakeRequest header(String name, String value) {
      headers.put(name, List.of(value));
      return this;
    }

    public FakeRequest cookie(String name, String value) {
      cookies.put(name, List.of(value));
      return this;
    }

    public FakeRequest withQueryParam(String name, String value) {
      queryParams.put(name, List.of(value));
      return this;
    }

    @Override
    public Optional<String> pathParam(String name) {
      return Optional.ofNullable(pathParams.get(name));
    }

    @Override
    public <T> Optional<T> pathParam(String name, Class<T> type) {
      return Optional.empty();
    }

    @Override
    public Optional<String> queryParam(String name) {
      List<String> values = queryParams.get(name);
      return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }

    @Override
    public <T> Optional<T> queryParam(String name, Class<T> type) {
      return Optional.empty();
    }

    @Override
    public List<String> queryParams(String name) {
      return queryParams.getOrDefault(name, List.of());
    }

    @Override
    public String body() {
      return body;
    }

    @Override
    public InputStream inputStream() {
      return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public <T> T body(MediaReader<T> reader) {
      return reader.read(inputStream());
    }

    @Override
    public Optional<String> header(String name) {
      List<String> values = headers.get(name);
      return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }

    @Override
    public <T> Optional<T> header(String name, Class<T> type) {
      return Optional.empty();
    }

    @Override
    public List<String> headers(String name) {
      return headers.getOrDefault(name, List.of());
    }

    @Override
    public Map<String, List<String>> headers() {
      return Map.copyOf(headers);
    }

    @Override
    public Optional<String> cookie(String name) {
      List<String> values = cookies.get(name);
      return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }

    @Override
    public <T> Optional<T> cookie(String name, Class<T> type) {
      return Optional.empty();
    }

    @Override
    public Map<String, List<String>> cookies() {
      return Map.copyOf(cookies);
    }

    @Override
    public String method() {
      return method;
    }

    @Override
    public String path() {
      return path;
    }

    @Override
    public String uri() {
      return uri;
    }
  }

  public static final class FakeResponse implements KestrelResponse {
    private int statusCode = 200;
    private final Map<String, String> headers = new LinkedHashMap<>();
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();

    @Override
    public int statusCode() {
      return statusCode;
    }

    @Override
    public KestrelResponse status(int code) {
      this.statusCode = code;
      return this;
    }

    @Override
    public KestrelResponse header(String name, String value) {
      headers.put(name, value);
      return this;
    }

    @Override
    public OutputStream outputStream() {
      return output;
    }

    @Override
    public void send() {}

    @Override
    public void send(String body) {
      try {
        output.write(body.getBytes(StandardCharsets.UTF_8));
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }
    }

    @Override
    public <T> void send(T body, MediaWriter<T> writer) {
      if (writer.contentType() != null && !writer.contentType().isBlank()) {
        header("Content-Type", writer.contentType());
      }
      writer.write(body, output);
    }

    @Override
    public void ok() {
      this.statusCode = 200;
    }

    @Override
    public void ok(String body) {
      this.statusCode = 200;
      send(body);
    }

    @Override
    public <T> void ok(T body, MediaWriter<T> writer) {
      status(200);
      send(body, writer);
    }

    @Override
    public void created(String location) {
      this.statusCode = 201;
      header("Location", location);
    }

    @Override
    public <T> void created(T body, MediaWriter<T> writer) {
      status(201);
      send(body, writer);
    }

    @Override
    public <T> void created(T body, MediaWriter<T> writer, String location) {
      header("Location", location);
      created(body, writer);
    }

    @Override
    public void noContent() {
      this.statusCode = 204;
    }

    @Override
    public void notFound() {
      this.statusCode = 404;
    }

    @Override
    public void notFound(String body) {
      this.statusCode = 404;
      send(body);
    }

    @Override
    public <T> void notFound(T body, MediaWriter<T> writer) {
      status(404);
      send(body, writer);
    }

    @Override
    public void badRequest(String body) {
      this.statusCode = 400;
      send(body);
    }

    @Override
    public <T> void badRequest(T body, MediaWriter<T> writer) {
      status(400);
      send(body, writer);
    }
  }

  public static final class TrackableInputStream extends ByteArrayInputStream {
    private boolean closed;
    private IOException closeException;

    public TrackableInputStream(byte[] buf) {
      super(buf);
    }

    public TrackableInputStream failOnClose(IOException ex) {
      this.closeException = ex;
      return this;
    }

    public boolean isClosed() {
      return closed;
    }

    @Override
    public void close() throws IOException {
      closed = true;
      if (closeException != null) {
        throw closeException;
      }
      super.close();
    }
  }

  public static final class TrackableOutputStream extends ByteArrayOutputStream {
    private boolean closed;
    private IOException closeException;

    public TrackableOutputStream failOnClose(IOException ex) {
      this.closeException = ex;
      return this;
    }

    public boolean isClosed() {
      return closed;
    }

    @Override
    public void close() throws IOException {
      closed = true;
      if (closeException != null) {
        throw closeException;
      }
      super.close();
    }
  }
}
