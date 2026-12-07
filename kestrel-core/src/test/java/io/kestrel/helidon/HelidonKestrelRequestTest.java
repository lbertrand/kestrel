package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import io.kestrel.TestKestrelFakes.TrackableInputStream;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.helidon.FakeServerRequest.FakeReadableEntity;
import io.kestrel.helidon.FakeServerRequest.FakeRoutedPath;
import io.kestrel.media.MediaReader;

import io.helidon.common.uri.UriQuery;
import io.helidon.http.HttpPrologue;
import io.helidon.http.Method;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class HelidonKestrelRequestTest {

  private FakeServerRequest helidonRequest;
  private HelidonKestrelRequest kestrelRequest;

  @BeforeEach
  void setUp() {
    helidonRequest = new FakeServerRequest();
    kestrelRequest = new HelidonKestrelRequest(helidonRequest);
  }

  @Test
  void testPathParam() {
    helidonRequest.path(new FakeRoutedPath("/users/value").param("name", "value"));
    assertThat(kestrelRequest.pathParam("name")).hasValue("value");
  }

  @Test
  void testPathParamAsType() {
    helidonRequest.path(new FakeRoutedPath("/users/123").param("id", "123").param("bad", "abc"));
    assertThat(kestrelRequest.pathParam("id", Long.class)).hasValue(123L);
    assertThat(kestrelRequest.pathParam("bad", Long.class)).isEmpty();
    assertThatThrownBy(() -> kestrelRequest.pathParam("id", java.math.BigDecimal.class))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Unsupported request parameter type");
  }

  @Test
  void testQueryParam() {
    helidonRequest.query(UriQuery.create("q=kestrel"));
    assertThat(kestrelRequest.queryParam("q")).hasValue("kestrel");
  }

  @Test
  void testQueryParamAsType() {
    helidonRequest.query(UriQuery.create("limit=10&bad=nope"));
    assertThat(kestrelRequest.queryParam("limit", Integer.class)).hasValue(10);
    assertThat(kestrelRequest.queryParam("bad", Integer.class)).isEmpty();
    assertThatThrownBy(() -> kestrelRequest.queryParam("limit", java.math.BigDecimal.class))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Unsupported request parameter type");
  }

  @Test
  void testQueryParams() {
    helidonRequest.query(UriQuery.create("tags=tag1&tags=tag2"));
    List<String> tags = kestrelRequest.queryParams("tags");
    assertThat(tags).containsExactly("tag1", "tag2");
    assertThatThrownBy(() -> tags.add("tag3")).isInstanceOf(UnsupportedOperationException.class);
    assertThat(kestrelRequest.queryParams("missing")).isEmpty();
  }

  @Test
  void testBodyAsString() {
    helidonRequest.content(new FakeReadableEntity("raw body"));
    assertThat(kestrelRequest.body()).isEqualTo("raw body");
  }

  @Test
  void testBodyWithMediaReaderReadsAndClosesStream() {
    TrackableInputStream stream =
        new TrackableInputStream("hello".getBytes(StandardCharsets.UTF_8));
    helidonRequest.content(new FakeReadableEntity(stream));

    MediaReader<String> reader =
        in -> {
          try {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
          } catch (IOException e) {
            throw new IllegalStateException(e);
          }
        };

    assertThat(kestrelRequest.body(reader)).isEqualTo("hello");
    assertThat(stream.isClosed()).isTrue();
  }

  @Test
  void testBodyWithNullMediaReaderThrows() {
    assertThatThrownBy(() -> kestrelRequest.body((MediaReader<String>) null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("reader");
  }

  @Test
  void testBodyWithMediaReaderPropagatesRuntimeExceptionAndClosesStream() {
    TrackableInputStream stream = new TrackableInputStream(new byte[0]);
    helidonRequest.content(new FakeReadableEntity(stream));

    MediaReader<String> failingReader =
        in -> {
          throw new IllegalArgumentException("bad payload");
        };

    assertThatThrownBy(() -> kestrelRequest.body(failingReader))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("bad payload");
    assertThat(stream.isClosed()).isTrue();
  }

  @Test
  void testBodyWithMediaReaderWrapsCloseIoException() {
    TrackableInputStream stream =
        new TrackableInputStream("ok".getBytes(StandardCharsets.UTF_8))
            .failOnClose(new IOException("close error"));
    helidonRequest.content(new FakeReadableEntity(stream));

    assertThatThrownBy(() -> kestrelRequest.body(in -> "ok"))
        .isInstanceOf(MediaMappingException.class)
        .hasMessageContaining("Failed to read request body")
        .hasCauseInstanceOf(IOException.class);
  }

  @Test
  void testHeadersAndTypedHeaderConversion() {
    UUID expectedUuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");
    helidonRequest.headers(
        FakeServerRequest.headersFromMap(
            Map.ofEntries(
                Map.entry("X-Str", List.of("abc")),
                Map.entry("X-Int", List.of("42")),
                Map.entry("X-Long", List.of("9000000000")),
                Map.entry("X-Double", List.of("3.14")),
                Map.entry("X-Float", List.of("2.5")),
                Map.entry("X-Short", List.of("7")),
                Map.entry("X-Bool", List.of("TRUE")),
                Map.entry("X-Bool-False", List.of("false")),
                Map.entry("X-Bool-Bad", List.of("maybe")),
                Map.entry("X-Uuid", List.of(expectedUuid.toString())),
                Map.entry("X-Bad-Num", List.of("not-a-number")),
                Map.entry("X-Bad-Uuid", List.of("not-a-uuid")),
                Map.entry("Accept", List.of("application/json", "text/plain")))));

    assertThat(kestrelRequest.header("X-Str")).hasValue("abc");
    assertThat(kestrelRequest.header("X-Str", String.class)).hasValue("abc");
    assertThat(kestrelRequest.header("X-Int", Integer.class)).hasValue(42);
    assertThat(kestrelRequest.header("X-Int", int.class)).hasValue(42);
    assertThat(kestrelRequest.header("X-Long", Long.class)).hasValue(9_000_000_000L);
    assertThat(kestrelRequest.header("X-Long", long.class)).hasValue(9_000_000_000L);
    assertThat(kestrelRequest.header("X-Double", Double.class)).hasValue(3.14d);
    assertThat(kestrelRequest.header("X-Double", double.class)).hasValue(3.14d);
    assertThat(kestrelRequest.header("X-Float", Float.class)).hasValue(2.5f);
    assertThat(kestrelRequest.header("X-Float", float.class)).hasValue(2.5f);
    assertThat(kestrelRequest.header("X-Short", Short.class)).hasValue((short) 7);
    assertThat(kestrelRequest.header("X-Short", short.class)).hasValue((short) 7);
    assertThat(kestrelRequest.header("X-Bool", Boolean.class)).hasValue(true);
    assertThat(kestrelRequest.header("X-Bool-False", boolean.class)).hasValue(false);
    assertThat(kestrelRequest.header("X-Bool-Bad", Boolean.class)).isEmpty();
    assertThat(kestrelRequest.header("X-Uuid", UUID.class)).hasValue(expectedUuid);
    assertThat(kestrelRequest.header("X-Bad-Num", Integer.class)).isEmpty();
    assertThat(kestrelRequest.header("X-Bad-Uuid", UUID.class)).isEmpty();
    assertThat(kestrelRequest.header("X-Missing", Long.class)).isEmpty();
    assertThat(kestrelRequest.headers("Accept")).containsExactly("application/json", "text/plain");
    assertThat(kestrelRequest.headers()).containsEntry("X-Str", List.of("abc"));
    assertThatThrownBy(() -> kestrelRequest.header("X-Str", java.math.BigDecimal.class))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Unsupported request parameter type");
  }

  @Test
  void testCookiesMethodPathAndUri() {
    helidonRequest
        .headers(FakeServerRequest.headersFromMap(Map.of("Cookie", List.of("sid=99"))))
        .prologue(HttpPrologue.create("HTTP/1.1", "HTTP", "1.1", Method.POST, "/orders", false))
        .path(new FakeRoutedPath("/orders"))
        .requestedUri(URI.create("http://localhost:8080/orders?dryRun=true"));

    assertThat(kestrelRequest.cookie("sid")).hasValue("99");
    assertThat(kestrelRequest.cookie("sid", Long.class)).hasValue(99L);
    assertThat(kestrelRequest.cookies()).containsEntry("sid", List.of("99"));
    assertThat(kestrelRequest.method()).isEqualTo("POST");
    assertThat(kestrelRequest.path()).isEqualTo("/orders");
    assertThat(kestrelRequest.uri()).isEqualTo("http://localhost:8080/orders?dryRun=true");

    helidonRequest.headers(FakeServerRequest.headersFromMap(Map.of()));
    assertThat(kestrelRequest.cookies()).isEmpty();
  }
}
