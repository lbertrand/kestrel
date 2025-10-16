package io.kestrel.media.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import io.kestrel.http.KestrelHeaders;

import org.junit.jupiter.api.Test;

class JsonMediaSupportTest {

  private final JsonMediaSupport support = new JsonMediaSupport();

  public record Person(String name) {}

  @Test
  void testMetadata() {
    assertThat(support.name()).isEqualTo("json-reflection");
  }

  @Test
  void shouldNotSupportRawTypes() {
    KestrelHeaders headers = mock(KestrelHeaders.class);

    assertThat(support.supports(headers, String.class)).isFalse();
    assertThat(support.supports(headers, byte[].class)).isFalse();
    assertThat(support.supports(headers, InputStream.class)).isFalse();
  }

  @Test
  void shouldSupportJsonTypeWithHeader() {
    KestrelHeaders headers = mock(KestrelHeaders.class);
    when(headers.contentType()).thenReturn(Optional.of("application/json"));

    assertThat(support.supports(headers, Object.class)).isTrue();
  }

  @Test
  void shouldSupportJsonTypeWithWildcardAccept() {
    KestrelHeaders headers = mock(KestrelHeaders.class);
    when(headers.contentType()).thenReturn(Optional.empty());
    when(headers.contains("Accept")).thenReturn(true);
    when(headers.all("Accept")).thenReturn(List.of("*/*"));

    assertThat(support.supports(headers, Object.class)).isTrue();
  }

  @Test
  void shouldNotSupportOtherTypes() {
    KestrelHeaders headers = mock(KestrelHeaders.class);
    when(headers.contentType()).thenReturn(Optional.empty());
    when(headers.contains("Accept")).thenReturn(false);

    assertThat(support.supports(headers, Object.class)).isFalse();
  }

  @Test
  void testReadWrite() {
    var person = new Person("Kestrel");
    var out = new ByteArrayOutputStream();
    support.write(out, person, Person.class, mock(KestrelHeaders.class));

    String json = out.toString(StandardCharsets.UTF_8);
    assertThat(json).contains("\"name\":\"Kestrel\"");

    var in = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
    Person read = support.read(in, Person.class, mock(KestrelHeaders.class));
    assertThat(read).isEqualTo(person);
  }

  @Test
  void testWriteNull() {
    var out = new ByteArrayOutputStream();
    support.write(out, null, Person.class, mock(KestrelHeaders.class));
    // JSON-B typically writes nothing or "null"
    assertThat(out.toString()).isIn("", "null");
  }

  @Test
  void testReadNull() {
    var in = new ByteArrayInputStream("null".getBytes(StandardCharsets.UTF_8));
    Person read = support.read(in, Person.class, mock(KestrelHeaders.class));
    assertThat(read).isNull();
  }

  @Test
  void testProvider() {
    var provider = new JsonMediaSupportProvider();
    assertThat(provider.configKey()).isEqualTo("json-reflection");
    assertThat(provider.weight()).isEqualTo(100.0);
    assertThat(provider.create(mock(io.helidon.common.config.Config.class), "test")).isNotNull();
  }
}
