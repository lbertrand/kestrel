package io.kestrel.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import io.kestrel.Config;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class SecurityEdgeCasesAndPrincipalTest {

  @Test
  void principalBuilderEqualityAndGuardsWorkAcrossAllFields() {
    Principal p1 =
        Principal.builder(" alice ")
            .role("ADMIN")
            .roles(Set.of("USER"))
            .permission("orders:read")
            .permissions(List.of("orders:*"))
            .claim("tenant", "acme")
            .claims(Map.of("tier", "pro"))
            .build();
    Principal p2 =
        Principal.builder("alice")
            .roles(Set.of("ADMIN", "USER"))
            .permissions(Set.of("orders:read", "orders:*"))
            .claims(Map.of("tenant", "acme", "tier", "pro"))
            .build();

    assertThat(p1).isEqualTo(p2).hasSameHashCodeAs(p2);
    assertThat(p1.toString()).contains("alice");
    assertThat(p1.hasRole("ADMIN")).isTrue();
    assertThat(p1.hasAnyRole("NONE", "USER")).isTrue();
    assertThat(p1.hasAnyRole("NONE")).isFalse();
    assertThat(p1.hasAllRoles("ADMIN", "USER")).isTrue();
    assertThat(p1.hasAllRoles("ADMIN", "NONE")).isFalse();
    assertThat(p1.hasPermission("orders:write")).isTrue();
    assertThat(p1.hasPermission("billing:read")).isFalse();
    assertThat(p1).isNotEqualTo(Principal.builder("bob").build());
    assertThat(p1).isNotEqualTo(Principal.builder("alice").build());
    assertThat(p1.claim("tenant")).contains("acme");
    assertThat(p1.claim("missing")).isEmpty();
    assertThatThrownBy(() -> Principal.builder("  ").build())
        .isInstanceOf(IllegalArgumentException.class);

    try (JwksKeySource jwks =
        new JwksKeySource(
            "http://127.0.0.1:1/jwks",
            io.kestrel.httpclient.KestrelHttpClient.create(
                io.kestrel.httpclient.KestrelHttpClient.builder().build()),
            true,
            Duration.ofSeconds(10),
            Duration.ofSeconds(10),
            Clock.fixed(Instant.parse("2026-06-01T12:00:00Z"), ZoneOffset.UTC))) {
      assertThatThrownBy(() -> jwks.resolveEntry("k1")).isInstanceOf(UnauthorizedException.class);
      assertThatThrownBy(() -> jwks.resolveEntry("k1"))
          .isInstanceOf(UnauthorizedException.class)
          .hasMessageContaining("cooldown");
    }
  }

  @Test
  void permissionMatcherHandlesWildcardsAndMalformedInputs() {
    assertThat(PermissionMatcher.matches("orders:read", "orders:read")).isTrue();
    assertThat(PermissionMatcher.matches("orders:*", "orders:write")).isTrue();
    assertThat(PermissionMatcher.matches("orders:*", "orders:a:b")).isTrue();
    assertThat(PermissionMatcher.matches("orders:*:read", "orders:123:read")).isTrue();
    assertThat(PermissionMatcher.matches("*", "anything")).isTrue();
    assertThat(PermissionMatcher.matches("orders:read", "")).isFalse();
    assertThat(PermissionMatcher.matches("", "orders:read")).isFalse();
    assertThat(PermissionMatcher.matches("orders:read", "orders:write")).isFalse();
  }

  @Test
  void jwtAuthenticatorValidatesClockSkewExpirationAndConfigLoading() throws Exception {
    byte[] secret = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    Instant now = Instant.parse("2026-06-01T12:00:00Z");
    Clock clock = Clock.fixed(now, ZoneOffset.UTC);

    JwtAuthenticator auth =
        JwtAuthenticator.builder()
            .hmacSecret(secret)
            .issuer("https://issuer.test")
            .audience("api")
            .clock(clock)
            .clockSkew(Duration.ofSeconds(10))
            .requireExpiration(true)
            .build();

    String expiredWithinSkew =
        signHs256(
            secret,
            "{\"sub\":\"u1\",\"iss\":\"https://issuer.test\",\"aud\":\"api\",\"exp\":"
                + (now.getEpochSecond() - 5)
                + "}");
    assertThat(auth.authenticate(bearerReq(expiredWithinSkew)).orElseThrow().subject())
        .isEqualTo("u1");

    String expiredOutsideSkew =
        signHs256(
            secret,
            "{\"sub\":\"u1\",\"iss\":\"https://issuer.test\",\"aud\":\"api\",\"exp\":"
                + (now.getEpochSecond() - 15)
                + "}");
    assertThatThrownBy(() -> auth.authenticate(bearerReq(expiredOutsideSkew)))
        .isInstanceOf(UnauthorizedException.class);

    String missingExp =
        signHs256(secret, "{\"sub\":\"u1\",\"iss\":\"https://issuer.test\",\"aud\":\"api\"}");
    assertThatThrownBy(() -> auth.authenticate(bearerReq(missingExp)))
        .isInstanceOf(UnauthorizedException.class);

    JwtAuthenticator cfgAuth =
        JwtAuthenticator.fromConfig(
            Config.fromMap(
                Map.of(
                    "kestrel.security.jwt.secret",
                    "0123456789abcdef0123456789abcdef",
                    "kestrel.security.jwt.issuer",
                    "https://issuer.test",
                    "kestrel.security.jwt.audience",
                    "api",
                    "kestrel.security.jwt.roles-claim",
                    "roles",
                    "kestrel.security.jwt.permissions-claim",
                    "perms",
                    "kestrel.security.jwt.clock-skew",
                    "PT5S",
                    "kestrel.security.jwt.jwks-cache-ttl",
                    "PT1M")),
            "kestrel.security.jwt");
    long futureExp = Instant.now().getEpochSecond() + 300;
    byte[] cfgSecret = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8);
    String cfgValid =
        signHs256(
            cfgSecret,
            "{\"sub\":\"u-cfg\",\"iss\":\"https://issuer.test\",\"aud\":\"api\","
                + "\"roles\":[\"admin\"],\"perms\":[\"read:all\"],\"exp\":"
                + futureExp
                + "}");
    Principal cfgPrincipal = cfgAuth.authenticate(bearerReq(cfgValid)).orElseThrow();
    assertThat(cfgPrincipal.hasRole("admin")).isTrue();
    assertThat(cfgPrincipal.hasPermission("read:all")).isTrue();

    String wrongIssuer =
        signHs256(
            cfgSecret,
            "{\"sub\":\"u-cfg\",\"iss\":\"https://wrong\",\"aud\":\"api\",\"exp\":"
                + futureExp
                + "}");
    assertThatThrownBy(() -> cfgAuth.authenticate(bearerReq(wrongIssuer)))
        .isInstanceOf(UnauthorizedException.class);

    String wrongAudience =
        signHs256(
            cfgSecret,
            "{\"sub\":\"u-cfg\",\"iss\":\"https://issuer.test\",\"aud\":\"other\",\"exp\":"
                + futureExp
                + "}");
    assertThatThrownBy(() -> cfgAuth.authenticate(bearerReq(wrongAudience)))
        .isInstanceOf(UnauthorizedException.class);

    JwtAuthenticator jwksCfgAuth =
        JwtAuthenticator.fromConfig(
            Config.fromMap(
                Map.of(
                    "kestrel.security.jwt.jwks-uri",
                    "http://127.0.0.1:1/jwks",
                    "kestrel.security.jwt.issuer",
                    "  ",
                    "kestrel.security.jwt.audience",
                    "  ",
                    "kestrel.security.jwt.roles-claim",
                    "  ",
                    "kestrel.security.jwt.permissions-claim",
                    "  ")),
            "kestrel.security.jwt");
    assertThat(jwksCfgAuth).isNotNull();
    jwksCfgAuth.close();
    assertThatThrownBy(
            () ->
                JwtAuthenticator.fromConfig(
                    Config.fromMap(
                        Map.of(
                            "kestrel.security.jwt.secret",
                            "  ",
                            "kestrel.security.jwt.jwks-uri",
                            "  ")),
                    "kestrel.security.jwt"))
        .isInstanceOf(IllegalStateException.class);
  }

  private static io.kestrel.KestrelRequest bearerReq(String token) {
    return (io.kestrel.KestrelRequest)
        java.lang.reflect.Proxy.newProxyInstance(
            io.kestrel.KestrelRequest.class.getClassLoader(),
            new Class<?>[] {io.kestrel.KestrelRequest.class},
            (p, m, a) ->
                switch (m.getName()) {
                  case "header" ->
                      a != null && a.length == 1 && "Authorization".equalsIgnoreCase((String) a[0])
                          ? java.util.Optional.of("Bearer " + token)
                          : java.util.Optional.empty();
                  case "headers" -> List.of();
                  case "pathParam", "queryParam", "cookie" -> java.util.Optional.empty();
                  case "queryParams" -> List.of();
                  case "cookies" -> Map.of();
                  case "method" -> "GET";
                  case "path", "uri" -> "/";
                  case "body" -> "";
                  case "inputStream" -> java.io.InputStream.nullInputStream();
                  default -> null;
                });
  }

  private static String signHs256(byte[] secret, String payloadJson) throws Exception {
    var enc = Base64.getUrlEncoder().withoutPadding();
    String header =
        enc.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    String payload = enc.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
    String signingInput = header + "." + payload;
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(secret, "HmacSHA256"));
    String sig = enc.encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
    return signingInput + "." + sig;
  }
}
