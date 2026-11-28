package io.kestrel.helidon;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;

import io.helidon.common.GenericType;
import io.helidon.common.context.Context;
import io.helidon.common.parameters.Parameters;
import io.helidon.common.socket.PeerInfo;
import io.helidon.common.uri.UriInfo;
import io.helidon.common.uri.UriQuery;
import io.helidon.http.Header;
import io.helidon.http.HttpPrologue;
import io.helidon.http.Method;
import io.helidon.http.RoutedPath;
import io.helidon.http.ServerRequestHeaders;
import io.helidon.http.WritableHeaders;
import io.helidon.http.media.ReadableEntity;
import io.helidon.webserver.ListenerContext;
import io.helidon.webserver.ProxyProtocolData;
import io.helidon.webserver.http.HttpSecurity;
import io.helidon.webserver.http.ServerRequest;

@org.jspecify.annotations.NullUnmarked
final class FakeServerRequest implements ServerRequest {

  private HttpPrologue prologue =
      HttpPrologue.create("HTTP/1.1", "HTTP", "1.1", Method.GET, "/", false);
  private ServerRequestHeaders headers = ServerRequestHeaders.create(WritableHeaders.create());
  private UriQuery query = UriQuery.create("");
  private UriInfo requestedUri =
      UriInfo.builder().scheme("http").host("localhost").port(8080).build();
  private FakeRoutedPath path = new FakeRoutedPath("/");
  private FakeReadableEntity content = new FakeReadableEntity("");

  FakeServerRequest prologue(HttpPrologue prologue) {
    this.prologue = prologue;
    return this;
  }

  FakeServerRequest headers(ServerRequestHeaders headers) {
    this.headers = headers;
    return this;
  }

  FakeServerRequest query(UriQuery query) {
    this.query = query;
    return this;
  }

  FakeServerRequest requestedUri(URI uri) {
    this.requestedUri =
        UriInfo.builder()
            .scheme(uri.getScheme())
            .host(uri.getHost())
            .port(uri.getPort())
            .path(uri.getRawPath())
            .query(UriQuery.create(uri.getRawQuery() != null ? uri.getRawQuery() : ""))
            .build();
    return this;
  }

  FakeServerRequest path(FakeRoutedPath path) {
    this.path = path;
    return this;
  }

  FakeServerRequest content(FakeReadableEntity content) {
    this.content = content;
    return this;
  }

  @Override
  public void reset() {}

  @Override
  public boolean isSecure() {
    return false;
  }

  @Override
  public RoutedPath path() {
    return path;
  }

  @Override
  public ReadableEntity content() {
    return content;
  }

  @Override
  public String socketId() {
    return "default";
  }

  @Override
  public String serverSocketId() {
    return "@default";
  }

  @Override
  public Context context() {
    return Context.create();
  }

  @Override
  public ListenerContext listenerContext() {
    return null;
  }

  @Override
  public HttpSecurity security() {
    return null;
  }

  @Override
  public boolean continueSent() {
    return false;
  }

  @Override
  public void streamFilter(UnaryOperator<InputStream> filterFunction) {}

  @Override
  public Optional<ProxyProtocolData> proxyProtocolData() {
    return Optional.empty();
  }

  @Override
  public HttpPrologue prologue() {
    return prologue;
  }

  @Override
  public ServerRequestHeaders headers() {
    return headers;
  }

  @Override
  public UriQuery query() {
    return query;
  }

  @Override
  public PeerInfo remotePeer() {
    return null;
  }

  @Override
  public PeerInfo localPeer() {
    return null;
  }

  @Override
  public String authority() {
    return "localhost";
  }

  @Override
  public void header(Header header) {}

  @Override
  public int id() {
    return 1;
  }

  @Override
  public UriInfo requestedUri() {
    return requestedUri;
  }

  static final class FakeRoutedPath implements RoutedPath {
    private final String rawPath;
    private final Map<String, List<String>> pathParams = new LinkedHashMap<>();

    FakeRoutedPath(String rawPath) {
      this.rawPath = rawPath;
    }

    FakeRoutedPath param(String name, String value) {
      pathParams.put(name, List.of(value));
      return this;
    }

    @Override
    public Parameters pathParameters() {
      return Parameters.create("path", pathParams);
    }

    @Override
    public RoutedPath absolute() {
      return this;
    }

    @Override
    public String rawPath() {
      return rawPath;
    }

    @Override
    public String rawPathNoParams() {
      return rawPath;
    }

    @Override
    public String path() {
      return rawPath;
    }

    @Override
    public Parameters matrixParameters() {
      return Parameters.empty("matrix");
    }

    @Override
    public void validate() {}
  }

  static final class FakeReadableEntity implements ReadableEntity {
    private final String text;
    private final InputStream stream;
    private boolean consumed;

    FakeReadableEntity(String text) {
      this.text = text;
      this.stream = new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    FakeReadableEntity(InputStream stream) {
      this.text = "";
      this.stream = stream;
    }

    @Override
    public InputStream inputStream() {
      return stream;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> T as(Class<T> type) {
      if (type == String.class) {
        return (T) text;
      }
      throw new UnsupportedOperationException("Unsupported type: " + type);
    }

    @Override
    public <T> T as(GenericType<T> type) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <T> Optional<T> asOptional(GenericType<T> type) {
      return Optional.empty();
    }

    @Override
    public boolean hasEntity() {
      return true;
    }

    @Override
    public boolean consumed() {
      return consumed;
    }

    @Override
    public ReadableEntity copy(Runnable onConsumed) {
      this.consumed = true;
      onConsumed.run();
      return this;
    }
  }

  static ServerRequestHeaders headersFromMap(Map<String, List<String>> values) {
    WritableHeaders<?> writable = WritableHeaders.create();
    values.forEach((k, list) -> writable.set(io.helidon.http.HeaderNames.create(k), list));
    return ServerRequestHeaders.create(writable);
  }
}
