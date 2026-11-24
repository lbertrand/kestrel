package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import io.kestrel.exception.MediaMappingException;
import io.kestrel.media.MediaReader;

import io.helidon.common.parameters.Parameters;
import io.helidon.http.RoutedPath;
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
    var optionalValue = mock(io.helidon.common.mapper.OptionalValue.class);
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
    var optionalValue = mock(io.helidon.common.mapper.OptionalValue.class);
    when(pathParams.first("id")).thenReturn(optionalValue);
    when(optionalValue.as(Long.class)).thenReturn(optionalValue);
    when(optionalValue.asOptional()).thenReturn(Optional.of(123L));

    assertThat(kestrelRequest.pathParam("id", Long.class)).hasValue(123L);
  }

  @Test
  void testQueryParam() {
    var query = mock(io.helidon.common.uri.UriQuery.class);
    when(helidonRequest.query()).thenReturn(query);
    var optionalValue = mock(io.helidon.common.mapper.OptionalValue.class);
    when(query.first("q")).thenReturn(optionalValue);
    when(optionalValue.asOptional()).thenReturn(Optional.of("kestrel"));

    assertThat(kestrelRequest.queryParam("q")).hasValue("kestrel");
  }

  @Test
  void testQueryParamAsType() {
    var query = mock(io.helidon.common.uri.UriQuery.class);
    when(helidonRequest.query()).thenReturn(query);
    var optionalValue = mock(io.helidon.common.mapper.OptionalValue.class);
    when(query.first("limit")).thenReturn(optionalValue);
    when(optionalValue.as(Integer.class)).thenReturn(optionalValue);
    when(optionalValue.asOptional()).thenReturn(Optional.of(10));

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
}
