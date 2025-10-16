package io.kestrel.staticfiles;

import io.kestrel.Kestrel;
import io.kestrel.testing.KestrelApp;
import io.kestrel.testing.KestrelClient;
import io.kestrel.testing.KestrelTest;

import org.junit.jupiter.api.Test;

@KestrelTest
class SecurityTest {

  @KestrelApp
  static Kestrel app() {
    return Kestrel.create().feature(StaticFiles.fromClasspath("static").at("/static")).build();
  }

  @Test
  void shouldBlockPathTraversal(KestrelClient client) {
    // Attack vector: try to access parent directory
    // Helidon generally returns 404 for traversal attempts
    client.get("/static/../secret.txt").exchange().expectStatus(404);
  }

  @Test
  void shouldBlockAbsolutePaths(KestrelClient client) {
    // Attack vector: absolute path
    // Note: The client might normalize the URI before sending, but assuming raw path sending:
    // Helidon should block this.
    // If the client normalizes, this test might be testing the client, not the server.
    // However, if we send "/static//etc/passwd", it's a valid URI path component but invalid for
    // static file lookup.

    client
        .get("/static/%2Fetc%2Fpasswd") // URL encoded /
        .exchange()
        .expectStatus(404);
  }
}
