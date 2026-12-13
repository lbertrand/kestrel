package io.kestrel.staticfiles;

import static org.assertj.core.api.Assertions.assertThatCode;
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

  @Test
  void validatesControlCharBoundariesAndNonMatchingSiblingPrefixAndPreExistingHeader() {
    assertThatThrownBy(() -> StaticFiles.fromClasspath("static\u001F"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> StaticFiles.fromClasspath("static\u007F"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatCode(() -> StaticFiles.fromClasspath("static").at("/")).doesNotThrowAnyException();
    assertThatCode(() -> StaticFiles.fromClasspath("static ")).doesNotThrowAnyException();
    assertThatThrownBy(() -> StaticFiles.fromClasspath("\\bad"))
        .isInstanceOf(IllegalArgumentException.class);
    var securityFeature =
        new StaticFiles.StaticSecurityHeadersFeature(
            java.util.List.of(new StaticFiles.StaticMapping("static", "/assets")));
    org.assertj.core.api.Assertions.assertThat(securityFeature.name())
        .isEqualTo("kestrel-static-security-headers");
    org.assertj.core.api.Assertions.assertThat(securityFeature.type())
        .isEqualTo("kestrel-static-security-headers");
    org.assertj.core.api.Assertions.assertThat(securityFeature.weight()).isEqualTo(1000.0d);
    assertThatThrownBy(() -> StaticFiles.fromClasspath("static/.."))
        .isInstanceOf(IllegalArgumentException.class);

    var server =
        Kestrel.create()
            .port(0)
            .feature(StaticFiles.fromClasspath("static").at("/assets"))
            .routes(
                r -> {
                  r.get("/assets2/other", (req, res) -> res.ok("sibling"));
                  r.get("/assets", (req, res) -> res.ok("exact"));
                })
            .start();
    try {
      var client = new KestrelClient(server.actualPort());
      client
          .get("/assets2/other")
          .exchange()
          .expectStatus(200)
          .expectNoHeader("X-Content-Type-Options");
      client
          .get("/assets")
          .exchange()
          .expectStatus(200)
          .expectHeader("X-Content-Type-Options", "nosniff");
    } finally {
      server.stop();
    }
  }
}
