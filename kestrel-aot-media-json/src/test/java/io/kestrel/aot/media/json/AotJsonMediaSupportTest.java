package io.kestrel.aot.media.json;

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

class AotJsonMediaSupportTest {

  private final AotJsonMediaSupport mediaSupport = new AotJsonMediaSupport();

  @Test
  void testName() {
    assertThat(mediaSupport.name()).isEqualTo("json-aot");
  }

  @Test
  void testSupports() {
    KestrelHeaders headers = mock(KestrelHeaders.class);

    // No headers
    assertThat(mediaSupport.supports(headers, Object.class)).isFalse();

    // Content-Type: application/json
    when(headers.contentType()).thenReturn(Optional.of("application/json"));
    assertThat(mediaSupport.supports(headers, Object.class)).isTrue();
    assertThat(mediaSupport.supports(headers, String.class)).isFalse(); // Should skip String

    // Accept: application/json
    when(headers.contentType()).thenReturn(Optional.empty());
    when(headers.contains("Accept")).thenReturn(true);
    when(headers.all("Accept")).thenReturn(List.of("application/json"));
    assertThat(mediaSupport.supports(headers, Object.class)).isTrue();

    // Accept: */*
    when(headers.all("Accept")).thenReturn(List.of("*/*"));
    assertThat(mediaSupport.supports(headers, Object.class)).isTrue();

    // Accept: text/plain
    when(headers.all("Accept")).thenReturn(List.of("text/plain"));
    assertThat(mediaSupport.supports(headers, Object.class)).isFalse();
  }

  @Test
  void testReadWrite() {
    String json = "{\"name\":\"test\"}";
    InputStream in = new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8));
    KestrelHeaders headers = mock(KestrelHeaders.class);

    // Read (using a simple record/class for testing if possible,
    // but AotJsonMediaSupport uses Avaje which needs generated code for DTOs.
    // However, it can handle Map or basic types without generation sometimes,
    // or we just verify it calls Jsonb correctly.
    // Since we don't have generated DTOs here in this unit test, let's use Map.

    java.util.Map<String, String> result = mediaSupport.read(in, java.util.Map.class, headers);
    assertThat(result).containsEntry("name", "test");

    ByteArrayOutputStream out = new ByteArrayOutputStream();
    mediaSupport.write(out, result, java.util.Map.class, headers);
    assertThat(out.toString(StandardCharsets.UTF_8)).contains("\"name\":\"test\"");
  }

  @Test
  void testProvider() {
    AotJsonMediaSupportProvider provider = new AotJsonMediaSupportProvider();
    assertThat(provider.configKey()).isEqualTo("json-aot");
    assertThat(provider.create(mock(io.helidon.common.config.Config.class), "json-aot"))
        .isNotNull();
  }
}
