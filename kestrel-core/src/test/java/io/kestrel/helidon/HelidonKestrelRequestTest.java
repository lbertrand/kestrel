package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import io.kestrel.exception.MediaMappingException;
import io.kestrel.media.MediaReader;

import io.helidon.common.parameters.Parameters;
import io.helidon.common.uri.UriInfo;
import io.helidon.http.HeaderNames;
import io.helidon.http.HttpPrologue;
import io.helidon.http.Method;
import io.helidon.http.RoutedPath;
import io.helidon.http.ServerRequestHeaders;
import io.helidon.webserver.http.ServerRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@org.jspecify.annotations.NullUnmarked
class HelidonKestrelRequestTest {

  @Mock private ServerRequest helidonRequest;

  private HelidonKestrelRequest kestrelRequest;

  @BeforeEach
  void setUp() {
    kestrelRequest = new HelidonKestrelRequest(helidonRequest);
  }

  @Test
  void testPathParam() {
    var path = mock(RoutedPath.class);
    when(helidonRequest.path()).thenReturn(path);
    var pathParams = mock(Parameters.class);
    when(path.pathParameters()).thenReturn(pathParams);
    io.helidon.common.mapper.OptionalValue<String> optionalValue = mock();
    when(pathParams.first("name")).thenReturn(optionalValue);
    when(optionalValue.asOptional()).thenReturn(Optional.of("value"));

    assertThat(kestrelRequest.pathParam("name")).hasValue("value");
  }

  @Test
  void testPathParamAsType() {
    var path = mock(RoutedPath.class);
    when(helidonRequest.path()).thenReturn(path);
    var pathParams = mock(Parameters.class);
    when(path.pathParameters()).thenReturn(pathParams);
    io.helidon.common.mapper.OptionalValue<String> optionalValue = mock();
    io.helidon.common.mapper.OptionalValue<Long> longValue = mock();
    when(pathParams.first("id")).thenReturn(optionalValue);
    when(optionalValue.as(Long.class)).thenReturn(longValue);
    when(longValue.asOptional()).thenReturn(Optional.of(123L));

    assertThat(kestrelRequest.pathParam("id", Long.class)).hasValue(123L);
  }

  @Test
  void testQueryParam() {
    var query = mock(io.helidon.common.uri.UriQuery.class);
    when(helidonRequest.query()).thenReturn(query);
    io.helidon.common.mapper.OptionalValue<String> optionalValue = mock();
    when(query.first("q")).thenReturn(optionalValue);
    when(optionalValue.asOptional()).thenReturn(Optional.of("kestrel"));

    assertThat(kestrelRequest.queryParam("q")).hasValue("kestrel");
  }

  @Test
  void testQueryParamAsType() {
    var query = mock(io.helidon.common.uri.UriQuery.class);
    when(helidonRequest.query()).thenReturn(query);
    io.helidon.common.mapper.OptionalValue<String> optionalValue = mock();
    io.helidon.common.mapper.OptionalValue<Integer> intValue = mock();
    when(query.first("limit")).thenReturn(optionalValue);
    when(optionalValue.as(Integer.class)).thenReturn(intValue);
    when(intValue.asOptional()).thenReturn(Optional.of(10));

    assertThat(kestrelRequest.queryParam("limit", Integer.class)).hasValue(10);
  }

  @Test
  void testQueryParams() {
    var query = mock(io.helidon.common.uri.UriQuery.class);
    when(helidonRequest.query()).thenReturn(query);
    when(query.all("tags")).thenReturn(List.of("tag1", "tag2"));

    assertThat(kestrelRequest.queryParams("tags")).containsExactly("tag1", "tag2");
  }

  @Test
  void testBodyAsString() {
    var content = mock(io.helidon.http.media.ReadableEntity.class);
    when(helidonRequest.content()).thenReturn(content);
    when(content.as(String.class)).thenReturn("raw body");

    assertThat(kestrelRequest.body()).isEqualTo("raw body");
  }

  @Test
  void testBodyWithMediaReaderReadsAndClosesStream() throws IOException {
    var content = mock(io.helidon.http.media.ReadableEntity.class);
    when(helidonRequest.content()).thenReturn(content);
    InputStream stream = spy(new ByteArrayInputStream("hello".getBytes(StandardCharsets.UTF_8)));
    when(content.inputStream()).thenReturn(stream);

    MediaReader<String> reader =
        in -> {
          try {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
          } catch (IOException e) {
            throw new IllegalStateException(e);
          }
        };

    assertThat(kestrelRequest.body(reader)).isEqualTo("hello");
    verify(stream).close();
  }

  @Test
  void testBodyWithNullMediaReaderThrows() {
    assertThatThrownBy(() -> kestrelRequest.body((MediaReader<String>) null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("reader");
  }

  @Test
  void testBodyWithMediaReaderPropagatesRuntimeExceptionAndClosesStream() throws IOException {
    var content = mock(io.helidon.http.media.ReadableEntity.class);
    when(helidonRequest.content()).thenReturn(content);
    InputStream stream = spy(new ByteArrayInputStream(new byte[0]));
    when(content.inputStream()).thenReturn(stream);

    MediaReader<String> failingReader =
        in -> {
          throw new IllegalArgumentException("bad payload");
        };

    assertThatThrownBy(() -> kestrelRequest.body(failingReader))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("bad payload");
    verify(stream).close();
  }

  @Test
  void testBodyWithMediaReaderWrapsCloseIoException() throws IOException {
    var content = mock(io.helidon.http.media.ReadableEntity.class);
    when(helidonRequest.content()).thenReturn(content);
    InputStream stream = spy(new ByteArrayInputStream("ok".getBytes(StandardCharsets.UTF_8)));
    doThrow(new IOException("close error")).when(stream).close();
    when(content.inputStream()).thenReturn(stream);

    assertThatThrownBy(() -> kestrelRequest.body(in -> "ok"))
        .isInstanceOf(MediaMappingException.class)
        .hasMessageContaining("Failed to read request body")
        .hasCauseInstanceOf(IOException.class);
  }

  @Test
  void testHeadersAndTypedHeaderConversion() {
    var headers = mock(ServerRequestHeaders.class);
    when(helidonRequest.headers()).thenReturn(headers);
    UUID expectedUuid = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");

    when(headers.first(HeaderNames.create("X-Str"))).thenReturn(Optional.of("abc"));
    when(headers.first(HeaderNames.create("X-Int"))).thenReturn(Optional.of("42"));
    when(headers.first(HeaderNames.create("X-Long"))).thenReturn(Optional.of("9000000000"));
    when(headers.first(HeaderNames.create("X-Double"))).thenReturn(Optional.of("3.14"));
    when(headers.first(HeaderNames.create("X-Float"))).thenReturn(Optional.of("2.5"));
    when(headers.first(HeaderNames.create("X-Short"))).thenReturn(Optional.of("7"));
    when(headers.first(HeaderNames.create("X-Bool"))).thenReturn(Optional.of("TRUE"));
    when(headers.first(HeaderNames.create("X-Bool-False"))).thenReturn(Optional.of("false"));
    when(headers.first(HeaderNames.create("X-Bool-Bad"))).thenReturn(Optional.of("maybe"));
    when(headers.first(HeaderNames.create("X-Uuid")))
        .thenReturn(Optional.of(expectedUuid.toString()));
    when(headers.first(HeaderNames.create("X-Bad-Num"))).thenReturn(Optional.of("not-a-number"));
    when(headers.first(HeaderNames.create("X-Bad-Uuid"))).thenReturn(Optional.of("not-a-uuid"));
    when(headers.first(HeaderNames.create("X-Missing"))).thenReturn(Optional.empty());
    when(headers.all(eq(HeaderNames.create("Accept")), any()))
        .thenReturn(List.of("application/json", "text/plain"));
    when(headers.toMap()).thenReturn(Map.of("X-Str", List.of("abc")));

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
    var headers = mock(ServerRequestHeaders.class);
    var cookies = mock(Parameters.class);
    io.helidon.common.mapper.OptionalValue<String> cookieVal = mock();
    when(helidonRequest.headers()).thenReturn(headers);
    when(headers.cookies()).thenReturn(cookies);
    when(cookies.first("sid")).thenReturn(cookieVal);
    when(cookieVal.asOptional()).thenReturn(Optional.of("99"));
    when(cookies.toMap()).thenReturn(Map.of("sid", List.of("99")));

    var prologue = HttpPrologue.create("HTTP/1.1", "HTTP", "1.1", Method.POST, "/orders", false);
    when(helidonRequest.prologue()).thenReturn(prologue);
    var routedPath = mock(RoutedPath.class);
    when(helidonRequest.path()).thenReturn(routedPath);
    when(routedPath.path()).thenReturn("/orders");
    var uriInfo = mock(UriInfo.class);
    when(helidonRequest.requestedUri()).thenReturn(uriInfo);
    when(uriInfo.toUri()).thenReturn(URI.create("http://localhost:8080/orders?dryRun=true"));

    assertThat(kestrelRequest.cookie("sid")).hasValue("99");
    assertThat(kestrelRequest.cookie("sid", Long.class)).hasValue(99L);
    assertThat(kestrelRequest.cookies()).containsEntry("sid", List.of("99"));
    assertThat(kestrelRequest.method()).isEqualTo("POST");
    assertThat(kestrelRequest.path()).isEqualTo("/orders");
    assertThat(kestrelRequest.uri()).isEqualTo("http://localhost:8080/orders?dryRun=true");

    when(cookies.toMap()).thenReturn(Map.of());
    assertThat(kestrelRequest.cookies()).isEmpty();
  }
}
