package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaWriter;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class ResponseTest {

  private static final MediaWriter<String> JSON_WRITER =
      new MediaWriter<>() {
        @Override
        public String contentType() {
          return MimeTypes.APPLICATION_JSON;
        }

        @Override
        public void write(String value, OutputStream out) {
          try {
            out.write(value.getBytes(StandardCharsets.UTF_8));
          } catch (IOException e) {
            throw new UncheckedIOException(e);
          }
        }
      };

  @Test
  void staticFactoriesPopulateExpectedFields() {
    var emptyOk = Response.ok();
    assertThat(emptyOk.status()).isEqualTo(200);
    assertThat(emptyOk.body()).isNull();
    assertThat(emptyOk.writer()).isNull();
    assertThat(emptyOk.headers()).isEmpty();

    var textOk = Response.ok("hello");
    assertThat(textOk.status()).isEqualTo(200);
    assertThat(textOk.body()).isEqualTo("hello");
    assertThat(textOk.writer()).isNull();

    var typedOk = Response.ok("json", JSON_WRITER);
    assertThat(typedOk.status()).isEqualTo(200);
    assertThat(typedOk.body()).isEqualTo("json");
    assertThat(typedOk.writer()).isSameAs(JSON_WRITER);

    var createdRaw = Response.created("new");
    assertThat(createdRaw.status()).isEqualTo(201);
    assertThat(createdRaw.body()).isEqualTo("new");

    var createdTyped = Response.created("new", JSON_WRITER);
    assertThat(createdTyped.status()).isEqualTo(201);
    assertThat(createdTyped.writer()).isSameAs(JSON_WRITER);

    var createdWithLocation = Response.created("new", JSON_WRITER, "/items/1");
    assertThat(createdWithLocation.status()).isEqualTo(201);
    assertThat(createdWithLocation.headers()).containsEntry(HttpHeaderNames.LOCATION, "/items/1");

    assertThat(Response.accepted().status()).isEqualTo(202);
    assertThat(Response.accepted("q").body()).isEqualTo("q");
    assertThat(Response.accepted("q", JSON_WRITER).writer()).isSameAs(JSON_WRITER);

    assertThat(Response.noContent().status()).isEqualTo(204);
    assertThat(Response.badRequest("bad").status()).isEqualTo(400);
    assertThat(Response.badRequest("bad", JSON_WRITER).status()).isEqualTo(400);
    assertThat(Response.notFound().status()).isEqualTo(404);
    assertThat(Response.notFound("missing").body()).isEqualTo("missing");
    assertThat(Response.notFound("missing", JSON_WRITER).status()).isEqualTo(404);
  }

  @Test
  void builderAndImmutableHeaderCopyPreserveInsertionOrder() {
    var built =
        Response.status(202)
            .header("X-First", "1")
            .header("X-Second", "2")
            .body("payload", JSON_WRITER);

    assertThat(built.status()).isEqualTo(202);
    assertThat(built.body()).isEqualTo("payload");
    assertThat(built.writer()).isSameAs(JSON_WRITER);
    assertThat(List.copyOf(built.headers().keySet())).containsExactly("X-First", "X-Second");
    assertThatThrownBy(() -> built.headers().put("X-Fail", "no"))
        .isInstanceOf(UnsupportedOperationException.class);

    var copied = built.header("X-Third", "3");
    assertThat(copied.headers()).containsKeys("X-First", "X-Second", "X-Third");
    assertThat(built.headers()).doesNotContainKey("X-Third");

    var builderBodyOnly = Response.status(201).header("X-A", "a").body("raw");
    assertThat(builderBodyOnly.status()).isEqualTo(201);
    assertThat(builderBodyOnly.body()).isEqualTo("raw");
    assertThat(builderBodyOnly.writer()).isNull();

    var emptyBuilt = Response.status(302).header(HttpHeaderNames.LOCATION, "/next").build();
    assertThat(emptyBuilt.status()).isEqualTo(302);
    assertThat(emptyBuilt.body()).isNull();
    assertThat(emptyBuilt.headers()).containsEntry(HttpHeaderNames.LOCATION, "/next");
  }

  @Test
  void nullValidationChecksRejectInvalidArguments() {
    assertThatThrownBy(() -> Response.ok("x", null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Response.created("x", null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Response.created("x", null, "/a"))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Response.created("x", JSON_WRITER, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Response.accepted("x", null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Response.badRequest("x", null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Response.notFound("x", null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Response.status(200).body("x", null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Response.status(200).header(null, "v"))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Response.status(200).header("k", null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Response.ok().header(null, "v"))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Response.ok().header("k", null))
        .isInstanceOf(NullPointerException.class);
  }
}
