package io.kestrel.example.aot;

import static org.assertj.core.api.Assertions.assertThat;

import io.kestrel.aot.testing.KestrelAotTest;
import io.kestrel.aot.testing.MockBean;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.security.Authenticator;
import io.kestrel.security.Principal;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

@KestrelAotTest(controllers = SecureRoutes.class)
class SecureRoutesSliceTest {

  @MockBean
  Authenticator mockAuth =
      req ->
          req.header("X-Test-User")
              .map(
                  user -> Principal.builder(user).role("VIEWER").permission("orders:read").build());

  @Test
  void sliceTestOverridesAuthenticatorWithMockBean(KestrelClient client) {
    client.get("/secure/me").exchange().expectStatus(401);

    client
        .get("/secure/me")
        .header("X-Test-User", "alice")
        .exchange()
        .expectStatus(200)
        .expectBody(JsonCodec.of(SecureProfile.class))
        .satisfies(p -> assertThat(p.subject()).isEqualTo("alice"));

    client
        .get("/secure/orders")
        .header("X-Test-User", "alice")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("orders-ok");

    client
        .get("/secure/owners/alice")
        .header("X-Test-User", "alice")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("owner:alice");

    client.get("/secure/owners/bob").header("X-Test-User", "alice").exchange().expectStatus(403);
  }
}
