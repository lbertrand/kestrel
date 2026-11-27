package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.kestrel.exception.ConstraintViolation;
import io.kestrel.exception.MediaMappingException;

import org.junit.jupiter.api.Test;

class ProblemDetailCodecTest {

  @Test
  void roundTripsStandardFieldsEscapesAndExtensions() {
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("count", 3L);
    extra.put("ratio", 1.5d);
    extra.put("nan", Double.NaN);
    extra.put("inf", Float.POSITIVE_INFINITY);
    extra.put("retryable", true);
    extra.put("nothing", null);
    extra.put("tags", List.of("a", "b"));
    extra.put("nested", Map.of("k", "v", "num", 7));
    extra.put(
        "violations",
        List.of(
            new ConstraintViolation("name", "blank", "NotBlank"),
            new ConstraintViolation("qty", "min 1")));
    extra.put("escaped", "quote\"slash\\ctrl\b\f\n\r\t\u0001");

    ProblemDetail original =
        ProblemDetail.of("https://errors.example.com/bad", "Bad \"Request\"", 400, "Line1\nLine2")
            .withInstance("/items/1")
            .withExtensions(extra);

    var out = new ByteArrayOutputStream();
    ProblemDetail.codec().write(original, out);
    String json = out.toString(StandardCharsets.UTF_8);

    assertThat(json)
        .contains("\"type\":\"https://errors.example.com/bad\"")
        .contains("\"title\":\"Bad \\\"Request\\\"\"")
        .contains("\"status\":400")
        .contains("\"nan\":null")
        .contains("\"inf\":null")
        .contains(
            "\"violations\":[{\"field\":\"name\",\"message\":\"blank\",\"rule\":\"NotBlank\"}");

    ProblemDetail decoded =
        ProblemDetail.codec().read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));

    assertThat(decoded.type()).isEqualTo(original.type());
    assertThat(decoded.title()).isEqualTo(original.title());
    assertThat(decoded.status()).isEqualTo(400);
    assertThat(decoded.detail()).isEqualTo("Line1\nLine2");
    assertThat(decoded.instance()).isEqualTo("/items/1");
    assertThat(decoded.extensions().get("count")).isEqualTo(3L);
    assertThat(decoded.extensions().get("ratio")).isEqualTo(1.5d);
    assertThat(decoded.extensions().get("retryable")).isEqualTo(true);
    assertThat(decoded.extensions()).containsEntry("nothing", null);
    assertThat(decoded.extensions().get("tags")).isEqualTo(List.of("a", "b"));
    assertThat(decoded.extensions().get("escaped")).isEqualTo("quote\"slash\\ctrl\b\f\n\r\t\u0001");
  }

  @Test
  void parsesUnicodeEscapesExponentsEmptyContainersAndBooleans() {
    String json =
        "{\"title\":\"Err\",\"status\":422,\"flag\":false,\"exp\":1.25e2,\"neg\":-4,"
            + "\"uni\":\"\\u0041\\/\",\"emptyArr\":[],\"emptyObj\":{}}";

    ProblemDetail decoded =
        ProblemDetail.codec().read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));

    assertThat(decoded.type()).isEqualTo("about:blank");
    assertThat(decoded.status()).isEqualTo(422);
    assertThat(decoded.extensions())
        .containsEntry("flag", false)
        .containsEntry("exp", 125.0d)
        .containsEntry("neg", -4L)
        .containsEntry("uni", "A/")
        .containsEntry("emptyArr", List.of())
        .containsEntry("emptyObj", Map.of());
  }

  @Test
  void rejectsMalformedJsonAndIoFailures() {
    List<String> invalidPayloads =
        List.of(
            "",
            "[]",
            "{\"title\":\"T\",\"status\":400} extra",
            "{\"title\":\"T\"}",
            "{\"status\":400}",
            "{\"title\":\"T\",\"status\":400.5}",
            "{\"title\":\"T\",\"status\":700}",
            "{\"type\":123,\"title\":\"T\",\"status\":400}",
            "{\"title\":\"T\",\"status\":400,\"detail\":9}",
            "{\"title\":\"T\",\"status\":400,\"x\":tru}",
            "{\"title\":\"T\",\"status\":400,\"x\":\"unterminated}",
            "{\"title\":\"T\",\"status\":400,\"x\":\"\\q\"}",
            "{\"title\":\"T\",\"status\":400,\"x\":\"\\u12\"}",
            "{\"title\":\"T\",\"status\":400,\"x\":\"\\uZZZZ\"}",
            "{\"title\":\"T\",\"status\":400,\"x\":-}",
            "{\"title\":\"T\",\"status\":400,\"x\":[1}",
            "{\"title\":\"T\",\"status\":400 \"y\":1}");

    for (String payload : invalidPayloads) {
      assertThatThrownBy(
              () ->
                  ProblemDetail.codec()
                      .read(new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8))))
          .as("Expected failure for payload: %s", payload)
          .isInstanceOf(MediaMappingException.class);
    }

    InputStream failingIn =
        new InputStream() {
          @Override
          public int read() throws IOException {
            throw new IOException("read boom");
          }

          @Override
          public int read(byte[] b, int off, int len) throws IOException {
            throw new IOException("read boom");
          }
        };
    assertThatThrownBy(() -> ProblemDetail.codec().read(failingIn))
        .isInstanceOf(MediaMappingException.class)
        .hasMessageContaining("Failed to read");

    OutputStream failingOut =
        new OutputStream() {
          @Override
          public void write(int b) throws IOException {
            throw new IOException("write boom");
          }
        };
    assertThatThrownBy(() -> ProblemDetail.codec().write(ProblemDetail.badRequest("x"), failingOut))
        .isInstanceOf(MediaMappingException.class)
        .hasMessageContaining("Failed to write");
  }
}
