package io.kestrel.security;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import io.kestrel.Kestrel;
import io.kestrel.testing.KestrelAppProvider;
import io.kestrel.testing.KestrelClient;
import io.kestrel.testing.KestrelTest;

import org.junit.jupiter.api.Test;

@KestrelTest(provider = SecurityFilterAndMapperTest.AppProvider.class)
class SecurityFilterAndMapperTest {

  private static final String SECRET = "kestrel-filter-test-secret-key-32b!";

  public static final class AppProvider implements KestrelAppProvider {
    public AppProvider() {}

    @Override
    public Kestrel createApp() {
      Authenticator auth = JwtAuthenticator.builder().hmacSecret(SECRET).build();
      return Kestrel.create()
          .filter(Security.filter(auth))
          .exceptionMapper(Security.exceptionMapper())
          .routes(
              r -> {
                r.get("/public", (req, res) -> res.ok("public"));
                r.get(
                    "/me",
                    (req, res) -> {
                      Principal p = SecurityContext.require();
                      res.ok(p.subject());
                    });
                r.get(
                    "/admin",
                    (req, res) -> {
                      Principal p = SecurityContext.require();
                      Authorization.requireAnyRole(p, "ADMIN");
                      res.ok("admin-ok");
                    });
                r.get(
                    "/boom",
                    (req, res) -> {
                      throw new IllegalStateException("boom");
                    });
              })
          .build();
    }
  }

  @Test
  void filterAndExceptionMapperHandlePublic401And403And200(KestrelClient client) throws Exception {
    client.get("/public").exchange().expectStatus(200).expectBody().isEqualTo("public");
    client.get("/boom").exchange().expectStatus(500);

    client.get("/me").exchange().expectStatus(401).expectHeader("WWW-Authenticate", "Bearer");

    String viewerToken = sign("viewer", "VIEWER");
    client
        .get("/me")
        .header("Authorization", "Bearer " + viewerToken)
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("viewer");

    client
        .get("/admin")
        .header("Authorization", "Bearer " + viewerToken)
        .exchange()
        .expectStatus(403);

    String adminToken = sign("boss", "ADMIN");
    client
        .get("/admin")
        .header("Authorization", "Bearer " + adminToken)
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("admin-ok");
  }

  private static String sign(String sub, String role) throws Exception {
    Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
    String h = enc.encodeToString("{\"alg\":\"HS256\"}".getBytes(StandardCharsets.UTF_8));
    String p =
        enc.encodeToString(
            ("{\"sub\":\"" + sub + "\",\"roles\":[\"" + role + "\"]}")
                .getBytes(StandardCharsets.UTF_8));
    String input = h + "." + p;
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    return input + "." + enc.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
  }
}
