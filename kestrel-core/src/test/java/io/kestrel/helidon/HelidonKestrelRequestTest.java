package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import io.helidon.common.parameters.Parameters;
import io.helidon.http.RoutedPath;
import io.helidon.http.media.MediaContext;
import io.helidon.webserver.http.ServerRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HelidonKestrelRequestTest {

  @Mock private ServerRequest helidonRequest;

  @Mock private MediaContext mediaContext;

  private HelidonKestrelRequest kestrelRequest;

  @BeforeEach
  void setUp() {
    kestrelRequest = new HelidonKestrelRequest(helidonRequest, mediaContext);
  }

  @Test
  void testPathParam() {
    var path = mock(RoutedPath.class);
    when(helidonRequest.path()).thenReturn(path);
    var pathParams = mock(Parameters.class);
    when(path.pathParameters()).thenReturn(pathParams);
    var optionalValue = mock(io.helidon.common.mapper.OptionalValue.class);
    when(pathParams.first("name")).thenReturn(optionalValue);
    when(optionalValue.asOptional()).thenReturn(java.util.Optional.of("value"));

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
    when(optionalValue.asOptional()).thenReturn(java.util.Optional.of(123L));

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
  void testBodyAsClass() {
    var content = mock(io.helidon.http.media.ReadableEntity.class);
    when(helidonRequest.content()).thenReturn(content);
    when(content.as(Integer.class)).thenReturn(42);

    assertThat(kestrelRequest.body(Integer.class)).isEqualTo(42);
  }

  @Test
  void testBodyAsClassFailure() {
    var content = mock(io.helidon.http.media.ReadableEntity.class);
    when(helidonRequest.content()).thenReturn(content);
    // Simulate Helidon throwing an exception when parsing fails
    when(content.as(Integer.class)).thenThrow(new RuntimeException("Parsing failed"));

    assertThrows(RuntimeException.class, () -> kestrelRequest.body(Integer.class));
  }
}
