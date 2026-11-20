package io.kestrel.media.json;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import io.kestrel.exception.MediaMappingException;

import io.avaje.jsonb.Json;
import org.junit.jupiter.api.Test;

public class InvalidJsonTest {

  private static final JsonCodec<SimpleDto> CODEC = JsonCodec.of(SimpleDto.class);

  @Json
  public record SimpleDto(String name) {}

  @Test
  void testMalformedJson() {
    String invalidJson = "{ \"name\": \"broken"; // Missing closing brace/quote
    InputStream in = new ByteArrayInputStream(invalidJson.getBytes(StandardCharsets.UTF_8));

    assertThatThrownBy(() -> CODEC.read(in))
        .isInstanceOf(MediaMappingException.class)
        .hasMessageContaining("Failed to deserialize JSON");
  }

  @Test
  void testEmptyBody() {
    InputStream in = new ByteArrayInputStream(new byte[0]);

    assertThatThrownBy(() -> CODEC.read(in))
        .isInstanceOf(MediaMappingException.class)
        .hasMessageContaining("Failed to deserialize JSON");
  }
}
