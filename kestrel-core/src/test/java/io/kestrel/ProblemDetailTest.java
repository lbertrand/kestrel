package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.kestrel.exception.ConstraintViolation;
import io.kestrel.exception.EntityNotFoundException;
import io.kestrel.exception.KestrelConstraintException;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class ProblemDetailTest {

  @Test
  void factoriesAndWithersBuildImmutableProblemDetails() {
    ProblemDetail base = ProblemDetail.of(400, "Bad Request", "Missing name");
    assertThat(base.type()).isEqualTo("about:blank");
    assertThat(base.title()).isEqualTo("Bad Request");
    assertThat(base.status()).isEqualTo(400);
    assertThat(base.detail()).isEqualTo("Missing name");
    assertThat(base.instance()).isNull();
    assertThat(base.extensions()).isEmpty();

    ProblemDetail enriched =
        base.withType("https://errors.example.com/validation")
            .withInstance("/products/42")
            .withExtension("traceId", "abc-123")
            .withExtensions(Map.of("retryable", false));

    assertThat(enriched.type()).isEqualTo("https://errors.example.com/validation");
    assertThat(enriched.instance()).isEqualTo("/products/42");
    assertThat(enriched.extensions())
        .containsEntry("traceId", "abc-123")
        .containsEntry("retryable", false);
    assertThat(base.extensions()).isEmpty();

    assertThat(ProblemDetail.of("https://err/custom", "Custom", 418, "teapot").type())
        .isEqualTo("https://err/custom");
    assertThat(ProblemDetail.badRequest("bad").status()).isEqualTo(400);
    assertThat(ProblemDetail.unauthorized("unauth").status()).isEqualTo(401);
    assertThat(ProblemDetail.forbidden("forb").status()).isEqualTo(403);
    assertThat(ProblemDetail.notFound("missing").status()).isEqualTo(404);
    assertThat(ProblemDetail.conflict("dup").status()).isEqualTo(409);
    assertThat(ProblemDetail.unprocessableEntity("unproc").status()).isEqualTo(422);
    assertThat(ProblemDetail.internalServerError("err").status()).isEqualTo(500);
    assertThat(ProblemDetail.codec().contentType()).isEqualTo(MimeTypes.APPLICATION_PROBLEM_JSON);
  }

  @Test
  void validatesTitleStatusAndExtensionKeys() {
    assertThat(new ProblemDetail("  ", "Ok", 200, null, null, null).type())
        .isEqualTo("about:blank");

    assertThatThrownBy(() -> ProblemDetail.of(400, " ", "detail"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("title");
    assertThatThrownBy(() -> ProblemDetail.of(99, "Low", "detail"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("status");
    assertThatThrownBy(() -> ProblemDetail.of(600, "High", "detail"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("status");

    Map<String, Object> blankKey = new LinkedHashMap<>();
    blankKey.put(" ", "val");
    assertThatThrownBy(() -> ProblemDetail.badRequest("x").withExtensions(blankKey))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("blank");

    for (String reserved : List.of("type", "title", "status", "detail", "instance")) {
      assertThatThrownBy(() -> ProblemDetail.badRequest("x").withExtension(reserved, "v"))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("collides");
      assertThatThrownBy(() -> ProblemDetail.badRequest("x").withExtensions(Map.of(reserved, "v")))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("collides");
    }
    assertThatThrownBy(() -> ProblemDetail.badRequest("x").withExtension(" ", "v"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("blank");
  }

  @Test
  void domainExceptionsCaptureStructuredMetadata() {
    var notFound = new EntityNotFoundException("Product", 42L);
    assertThat(notFound.getMessage()).isEqualTo("Product not found: 42");
    assertThat(new EntityNotFoundException("Gone").getMessage()).isEqualTo("Gone");

    var single = new KestrelConstraintException("name", "must not be blank");
    assertThat(single.violations())
        .containsExactly(new ConstraintViolation("name", "must not be blank"));

    var multi =
        new KestrelConstraintException(
            List.of(new ConstraintViolation("price", "must be positive", "Positive")));
    assertThat(multi.getMessage()).isEqualTo("Request validation failed");
    assertThat(multi.violations()).hasSize(1);
    assertThat(multi.violations().getFirst().rule()).isEqualTo("Positive");

    assertThatThrownBy(() -> new ConstraintViolation(" ", "msg"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ConstraintViolation("field", " "))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
