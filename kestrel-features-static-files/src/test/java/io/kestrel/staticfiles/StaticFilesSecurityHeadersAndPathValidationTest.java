package io.kestrel.staticfiles;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.kestrel.Kestrel;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class StaticFilesSecurityHeadersAndPathValidationTest {

  @Test
  void rejectsTraversalControlCharsAndNonRootContexts() {
    assertThatThrownBy(() -> StaticFiles.fromClasspath(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> StaticFiles.fromClasspath("../secret"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> StaticFiles.fromClasspath("./static"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> StaticFiles.fromClasspath("static\\files"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> StaticFiles.fromClasspath("static//files"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> StaticFiles.fromClasspath("static\n"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> StaticFiles.fromClasspath("static").at("static"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> StaticFiles.fromClasspath("static").at("/static/../etc"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void emitsNoSniffHeaderOnStaticPrefixOnly() {
    var server =
        Kestrel.create()
            .port(0)
            .feature(StaticFiles.fromClasspath("static").at("/static"))
            .routes(r -> r.get("/api/ping", (req, res) -> res.ok("pong")))
            .start();
    try {
      var client = new KestrelClient(server.actualPort());
      client
          .get("/static/hello.txt")
          .exchange()
          .expectStatus(200)
          .expectHeader("X-Content-Type-Options", "nosniff")
          .expectBody()
          .isEqualTo("hello static");

      client
          .get("/api/ping")
          .exchange()
          .expectStatus(200)
          .expectNoHeader("X-Content-Type-Options")
          .expectBody()
          .isEqualTo("pong");
    } finally {
      server.stop();
    }
  }

  @Test
  void emitsNoSniffHeaderWhenMappedAtRootContext() {
    var server = Kestrel.create().port(0).feature(StaticFiles.fromClasspath("static")).start();
    try {
      var client = new KestrelClient(server.actualPort());
      client
          .get("/hello.txt")
          .exchange()
          .expectStatus(200)
          .expectHeader("X-Content-Type-Options", "nosniff")
          .expectBody()
          .isEqualTo("hello static");
    } finally {
      server.stop();
    }
  }

  @Test
  void emitsNoSniffHeaderWhenContextHasTrailingSlash() {
    var server =
        Kestrel.create()
            .port(0)
            .feature(StaticFiles.fromClasspath("static").at("/assets/"))
            .start();
    try {
      var client = new KestrelClient(server.actualPort());
      client
          .get("/assets/hello.txt")
          .exchange()
          .expectStatus(200)
          .expectHeader("X-Content-Type-Options", "nosniff")
          .expectBody()
          .isEqualTo("hello static");
    } finally {
      server.stop();
    }
  }
}
