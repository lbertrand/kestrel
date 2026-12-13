package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

import io.kestrel.Kestrel;
import io.kestrel.MimeTypes;
import io.kestrel.exception.EntityNotFoundException;
import io.kestrel.exception.KestrelConstraintException;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaWriter;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class HelidonKestrelExceptionMappingTest {

  private static final MediaWriter<String> JSON_ERROR_WRITER =
      new MediaWriter<>() {
        @Override
        public String contentType() {
          return MimeTypes.APPLICATION_JSON;
        }

        @Override
        public void write(String value, OutputStream out) {
          try {
            out.write(("{\"error\":\"" + value + "\"}").getBytes(StandardCharsets.UTF_8));
          } catch (IOException e) {
            throw new UncheckedIOException(e);
          }
        }
      };

  private Kestrel server;
  private HttpClient client;
  private URI baseUri;

  @BeforeEach
  void setUp() {
    server =
        Kestrel.create()
            .port(0)
            .filter(
                (req, res, chain) -> {
                  if (req.queryParam("failFilter").isPresent()) {
                    throw new SecurityException("denied-by-filter");
                  }
                  chain.next();
                })
            .exception(
                DomainException.class,
                (ex, req, res) -> res.status(422).send("domain:" + ex.getMessage()))
            .exception(
                NotFoundException.class,
                (ex, req, res) -> res.notFound(ex.getMessage(), JSON_ERROR_WRITER))
            .exceptionMapper(
                (throwable, req, res) -> {
                  if (throwable instanceof SecurityException ex) {
                    res.status(403).send("forbidden:" + ex.getMessage());
                    return true;
                  }
                  return false;
                })
            .routes(
                router -> {
                  router.get(
                      "/missing",
                      (req, res) -> {
                        throw new NotFoundException("item-42");
                      });
                  router.get(
                      "/domain",
                      (req, res) -> {
                        throw new DomainException("invalid");
                      });
                  router.get(
                      "/unmapped",
                      (req, res) -> {
                        throw new IllegalStateException("unmapped-boom");
                      });
                  router.get("/filtered", (req, res) -> res.ok("ok"));
                  router.group(
                      "/scoped",
                      scoped -> {
                        scoped.exception(
                            DomainException.class,
                            (ex, req, res) -> res.status(410).send("scoped:" + ex.getMessage()));
                        scoped.get(
                            "/domain",
                            (req, res) -> {
                              throw new DomainException("override");
                            });
                        scoped.get(
                            "/fallthrough",
                            (req, res) -> {
                              throw new SecurityException("global-fallback");
                            });
                        scoped.group(
                            "/inner",
                            inner -> {
                              inner.exception(
                                  DomainException.class,
                                  (ex, req, res) ->
                                      res.status(418).send("inner:" + ex.getMessage()));
                              inner.get(
                                  "/domain",
                                  (req, res) -> {
                                    throw new DomainException("nested");
                                  });
                            });
                      });
                })
            .start();

    client = HttpClient.newHttpClient();
    baseUri = URI.create("http://localhost:" + server.actualPort());
  }

  @AfterEach
  void tearDown() {
    if (server != null) {
      server.stop();
    }
  }

  @Test
  void shouldMapSubclassExceptionBeforeSuperclassAndWriteMediaBody() throws Exception {
    HttpResponse<String> response = get("/missing");

    assertThat(response.statusCode()).isEqualTo(404);
    assertThat(response.headers().firstValue(HttpHeaderNames.CONTENT_TYPE))
        .hasValue(MimeTypes.APPLICATION_JSON);
    assertThat(response.body()).isEqualTo("{\"error\":\"item-42\"}");
  }

  @Test
  void shouldMapFilterExceptionThroughCustomExceptionMapper() throws Exception {
    HttpResponse<String> response = get("/filtered?failFilter=true");

    assertThat(response.statusCode()).isEqualTo(403);
    assertThat(response.body()).isEqualTo("forbidden:denied-by-filter");
  }

  @Test
  void shouldMapSuperclassExceptionWhenNoMoreSpecificHandlerExists() throws Exception {
    HttpResponse<String> response = get("/domain");

    assertThat(response.statusCode()).isEqualTo(422);
    assertThat(response.body()).isEqualTo("domain:invalid");
  }

  @Test
  void shouldPropagateUnmappedExceptionAsInternalServerError() throws Exception {
    HttpResponse<String> response = get("/unmapped");

    assertThat(response.statusCode()).isEqualTo(500);
  }

  @Test
  void shouldPreferInnermostScopedExceptionHandlerAndFallThroughToGlobal() throws Exception {
    HttpResponse<String> scoped = get("/scoped/domain");
    assertThat(scoped.statusCode()).isEqualTo(410);
    assertThat(scoped.body()).isEqualTo("scoped:override");

    HttpResponse<String> inner = get("/scoped/inner/domain");
    assertThat(inner.statusCode()).isEqualTo(418);
    assertThat(inner.body()).isEqualTo("inner:nested");

    HttpResponse<String> fallthrough = get("/scoped/fallthrough");
    assertThat(fallthrough.statusCode()).isEqualTo(403);
    assertThat(fallthrough.body()).isEqualTo("forbidden:global-fallback");

    // Sibling /domain route still uses global mapper
    HttpResponse<String> global = get("/domain");
    assertThat(global.statusCode()).isEqualTo(422);
    assertThat(global.body()).isEqualTo("domain:invalid");
  }

  @Test
  void shouldAutoMapStandardKestrelExceptionsWithDefaultsAndAllowCustomOverride() throws Exception {
    Kestrel defaultServer =
        Kestrel.create()
            .port(0)
            .routes(
                router -> {
                  router.get(
                      "/invalid",
                      (req, res) -> {
                        throw new KestrelConstraintException("quantity", "must be >= 1");
                      });
                  router.get(
                      "/entity-missing",
                      (req, res) -> {
                        throw new EntityNotFoundException("Order", 99L);
                      });
                  router.get(
                      "/boom",
                      (req, res) -> {
                        throw new IllegalStateException("unexpected");
                      });
                })
            .start();
    try {
      URI defaultUri = URI.create("http://localhost:" + defaultServer.actualPort());
      HttpResponse<String> invalid =
          client.send(
              HttpRequest.newBuilder(defaultUri.resolve("/invalid")).GET().build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(invalid.statusCode()).isEqualTo(400);
      assertThat(invalid.headers().firstValue(HttpHeaderNames.CONTENT_TYPE))
          .hasValue(MimeTypes.APPLICATION_PROBLEM_JSON);
      assertThat(invalid.body()).contains("Validation failed").contains("must be >= 1");

      HttpResponse<String> missing =
          client.send(
              HttpRequest.newBuilder(defaultUri.resolve("/entity-missing")).GET().build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(missing.statusCode()).isEqualTo(404);
      assertThat(missing.headers().firstValue(HttpHeaderNames.CONTENT_TYPE))
          .hasValue(MimeTypes.APPLICATION_PROBLEM_JSON);

      HttpResponse<String> boom =
          client.send(
              HttpRequest.newBuilder(defaultUri.resolve("/boom")).GET().build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(boom.statusCode()).isEqualTo(500);
    } finally {
      defaultServer.stop();
    }

    Kestrel overrideServer =
        Kestrel.create()
            .port(0)
            .exception(
                EntityNotFoundException.class,
                (ex, req, res) -> res.status(410).send("custom:" + ex.getMessage()))
            .routes(
                router ->
                    router.get(
                        "/entity-missing",
                        (req, res) -> {
                          throw new EntityNotFoundException("Order", 99L);
                        }))
            .start();
    try {
      URI overrideUri = URI.create("http://localhost:" + overrideServer.actualPort());
      HttpResponse<String> custom =
          client.send(
              HttpRequest.newBuilder(overrideUri.resolve("/entity-missing")).GET().build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(custom.statusCode()).isEqualTo(410);
      assertThat(custom.body()).isEqualTo("custom:Order not found: 99");
    } finally {
      overrideServer.stop();
    }
  }

  private HttpResponse<String> get(String path) throws Exception {
    HttpRequest request = HttpRequest.newBuilder(baseUri.resolve(path)).GET().build();
    return client.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static class DomainException extends RuntimeException {
    private DomainException(String message) {
      super(message);
    }
  }

  private static final class NotFoundException extends DomainException {
    private NotFoundException(String message) {
      super(message);
    }
  }
}
