package io.kestrel.media.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import io.kestrel.exception.MediaMappingException;
import io.kestrel.exception.PayloadTooLargeException;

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

  @Test
  void rejectsDeeplyNestedUnknownJsonWithoutStackOverflow() {
    String deep = "{\"name\":\"ok\",\"unknown\":" + "[".repeat(500) + "1" + "]".repeat(500) + "}";
    InputStream in = new ByteArrayInputStream(deep.getBytes(StandardCharsets.UTF_8));

    assertThatThrownBy(() -> CODEC.read(in))
        .isInstanceOf(MediaMappingException.class)
        .hasMessageContaining("nesting depth");
  }

  @Test
  void allowsBracketsInsideJsonStringLiterals() {
    String text = "{\"name\":\"" + "[".repeat(200) + "\\\"" + "]".repeat(200) + "\"}";
    SimpleDto dto = CODEC.read(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
    assertThat(dto.name()).hasSize(401);
  }

  @Test
  void rejectsOversizedJsonPayloadWithPayloadTooLargeException() {
    JsonCodec<SimpleDto> limited = CODEC.withLimits(32, 16);
    String large = "{\"name\":\"" + "a".repeat(64) + "\"}";
    InputStream in = new ByteArrayInputStream(large.getBytes(StandardCharsets.UTF_8));

    assertThatThrownBy(() -> limited.read(in)).isInstanceOf(PayloadTooLargeException.class);
  }

  @Test
  void cachesGenericTypeCodecs() {
    assertThat(JsonCodec.of(JsonTypes.listOf(SimpleDto.class)))
        .isSameAs(JsonCodec.of(JsonTypes.listOf(SimpleDto.class)));
  }
}
