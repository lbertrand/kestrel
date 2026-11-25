package io.kestrel.example.aot;

import io.kestrel.aot.testing.KestrelAotTest;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

@KestrelAotTest(controllers = {InspectRoutes.class, HelloRoutes.class})
class InspectRoutesTest {

  @Test
  void shouldBindHeadersCookiesRequestMetadataAndScopedFilter(KestrelClient client) {
    client
        .get("/inspect")
        .header("X-Client", "mobile")
        .header("Cookie", "session=abc-123")
        .exchange()
        .expectStatus(200)
        .expectHeader("X-Inspect-Filter", "active")
        .expectBody()
        .isEqualTo("GET:/inspect:mobile:abc-123");

    client
        .get("/hello")
        .exchange()
        .expectStatus(200)
        .expectNoHeader("X-Inspect-Filter")
        .expectBody()
        .isEqualTo("Hello, World!");
  }
}
