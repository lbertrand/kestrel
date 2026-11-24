package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.NoSuchElementException;

import io.kestrel.exception.ConstraintViolation;
import io.kestrel.exception.EntityNotFoundException;
import io.kestrel.exception.KestrelConstraintException;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.http.HttpHeaderNames;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class ProblemDetailMapperTest {

  private Kestrel server;

  @AfterEach
  void tearDown() {
    if (server != null) {
      server.stop();
    }
  }

  @Test
  void mapsStandardExceptionsAndSupportsInternalFallback() {
    var mapper = ProblemDetailMapper.defaults();
    var fallback = mapper.withInternalErrorFallback();

    assertThat(mapper.handle(null, null, null)).isFalse();
    assertThat(mapper.handle(new IllegalStateException("unmapped"), null, null)).isFalse();

    server =
        Kestrel.create()
            .port(0)
            .exceptionMapper(fallback)
            .routes(
                r -> {
                  r.get(
                      "/not-found",
                      (req, res) -> {
                        throw new EntityNotFoundException("Product", 9);
                      });
                  r.get(
                      "/constraint",
                      (req, res) -> {
                        throw new KestrelConstraintException(
                            "Invalid input",
                            List.of(
                                new ConstraintViolation("name", "must not be blank", "NotBlank")));
                      });
                  r.get(
                      "/media",
                      (req, res) -> {
                        throw new MediaMappingException("Malformed JSON");
                      });
                  r.get(
                      "/illegal",
                      (req, res) -> {
                        throw new IllegalArgumentException("Bad arg");
                      });
                  r.get(
                      "/missing-elem",
                      (req, res) -> {
                        throw new NoSuchElementException("No param");
                      });
                  r.get(
                      "/boom",
                      (req, res) -> {
                        throw new IllegalStateException("secret internal detail");
                      });
                  r.get(
                      "/direct-response",
                      req -> Response.problem(ProblemDetail.conflict("Already exists")));
                })
            .start();

    HttpClient client = HttpClient.newHttpClient();
    URI base = URI.create("http://localhost:" + server.actualPort());

    assertProblem(client, base.resolve("/not-found"), 404, "Not Found", "Product not found: 9");
    assertProblem(client, base.resolve("/constraint"), 400, "Bad Request", "Invalid input");
    assertProblem(client, base.resolve("/media"), 400, "Invalid Request Body", "Malformed JSON");
    assertProblem(client, base.resolve("/illegal"), 400, "Bad Request", "Bad arg");
    assertProblem(client, base.resolve("/missing-elem"), 400, "Bad Request", "No param");
    assertProblem(
        client,
        base.resolve("/boom"),
        500,
        "Internal Server Error",
        "An unexpected error occurred");
    assertProblem(client, base.resolve("/direct-response"), 409, "Conflict", "Already exists");
  }

  private void assertProblem(HttpClient client, URI uri, int status, String title, String detail) {
    try {
      HttpResponse<byte[]> response =
          client.send(
              HttpRequest.newBuilder(uri).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
      assertThat(response.statusCode()).isEqualTo(status);
      assertThat(response.headers().firstValue(HttpHeaderNames.CONTENT_TYPE))
          .hasValue(MimeTypes.APPLICATION_PROBLEM_JSON);
      ProblemDetail parsed =
          ProblemDetail.codec().read(new java.io.ByteArrayInputStream(response.body()));
      assertThat(parsed.status()).isEqualTo(status);
      assertThat(parsed.title()).isEqualTo(title);
      assertThat(parsed.detail()).isEqualTo(detail);
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }
}
