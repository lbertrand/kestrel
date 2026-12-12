package io.kestrel.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import io.kestrel.Kestrel;
import io.kestrel.KestrelRequest;
import io.kestrel.http.CapturingResponse;
import io.kestrel.httpclient.KestrelHttpClient;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class JwtAndJwksSecurityHardeningTest {

  private static final String SECRET = "kestrel-phase47-security-secret-32b!";

  @Test
  void rejectsCritNonNumericExpNbfAndSupportsRequireExpiration() throws Exception {
    JwtAuthenticator auth = JwtAuthenticator.builder().hmacSecret(SECRET).build();
    JwtAuthenticator strictAuth =
        JwtAuthenticator.builder().hmacSecret(SECRET).requireExpiration(true).build();

    String critToken = signHs256("{\"alg\":\"HS256\",\"crit\":[\"x-custom\"]}", "{\"sub\":\"u1\"}");
    assertThatThrownBy(
            () ->
                auth.authenticate(
                    JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + critToken))))
        .isInstanceOf(UnauthorizedException.class)
        .hasMessageContaining("critical");

    String strExp = signHs256("{\"alg\":\"HS256\"}", "{\"sub\":\"u1\",\"exp\":\"9999999999\"}");
    assertThatThrownBy(
            () ->
                auth.authenticate(
                    JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + strExp))))
        .isInstanceOf(UnauthorizedException.class)
        .hasMessageContaining("exp");

    String strNbf = signHs256("{\"alg\":\"HS256\"}", "{\"sub\":\"u1\",\"nbf\":\"bad\"}");
    assertThatThrownBy(
            () ->
                auth.authenticate(
                    JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + strNbf))))
        .isInstanceOf(UnauthorizedException.class)
        .hasMessageContaining("nbf");

    String noExp = signHs256("{\"alg\":\"HS256\"}", "{\"sub\":\"u1\"}");
    assertThat(
            auth.authenticate(JwtAuthenticatorTest.mockRequest(Optional.of("Bearer\t" + noExp)))
                .orElseThrow()
                .subject())
        .isEqualTo("u1");
    assertThatThrownBy(
            () ->
                strictAuth.authenticate(
                    JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + noExp))))
        .isInstanceOf(UnauthorizedException.class)
        .hasMessageContaining("exp");

    String hugeExp = signHs256("{\"alg\":\"HS256\"}", "{\"sub\":\"u1\",\"exp\":9999999999999999}");
    assertThatThrownBy(
            () ->
                auth.authenticate(
                    JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + hugeExp))))
        .isInstanceOf(UnauthorizedException.class)
        .hasMessageContaining("exp");

    String validWithExp =
        signHs256("{\"alg\":\"HS256\"}", "{\"sub\":\"u1\",\"exp\":4102444800,\"nbf\":1}");
    assertThat(
            strictAuth
                .authenticate(
                    JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + validWithExp)))
                .orElseThrow()
                .subject())
        .isEqualTo("u1");
  }

  @Test
  void jwksEnforcesFailureCooldownRejectsSpoofedKey0AndWeakRsaKeys() throws Exception {
    AtomicInteger fetches = new AtomicInteger();
    Kestrel jwksServer =
        Kestrel.create()
            .port(0)
            .routes(
                r ->
                    r.get(
                        "/jwks",
                        (req, res) -> {
                          fetches.incrementAndGet();
                          res.status(503).send("down");
                        }))
            .start();

    try (JwksKeySource source =
        new JwksKeySource(
            "http://localhost:" + jwksServer.actualPort() + "/jwks",
            KestrelHttpClient.create(),
            true,
            Duration.ofMinutes(5),
            Duration.ofSeconds(30),
            Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC))) {
      assertThatThrownBy(() -> source.resolveKey("k1")).isInstanceOf(UnauthorizedException.class);
      assertThat(fetches.get()).isEqualTo(1);
      // Second call within cooldown does not stampede JWKS endpoint
      assertThatThrownBy(() -> source.resolveKey("k1")).isInstanceOf(UnauthorizedException.class);
      assertThat(fetches.get()).isEqualTo(1);
    } finally {
      jwksServer.stop();
    }

    // Separate kid-less lookup & weak 1024-bit RSA rejection
    KeyPairGenerator kpg1024 = KeyPairGenerator.getInstance("RSA");
    kpg1024.initialize(1024);
    KeyPair weakKp = kpg1024.generateKeyPair();
    RSAPublicKey weakPub = (RSAPublicKey) weakKp.getPublic();

    KeyPairGenerator kpg2048 = KeyPairGenerator.getInstance("RSA");
    kpg2048.initialize(2048);
    KeyPair strongKp = kpg2048.generateKeyPair();
    RSAPublicKey strongPub = (RSAPublicKey) strongKp.getPublic();

    String jwksJson =
        "{\"keys\":["
            + "{\"kty\":\"RSA\",\"use\":\"enc\",\"kid\":\"enc1\"},"
            + "{\"kty\":\"RSA\",\"kid\":\"weak\",\"n\":\""
            + Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(weakPub.getModulus().toByteArray())
            + "\",\"e\":\""
            + Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(weakPub.getPublicExponent().toByteArray())
            + "\"},"
            + "{\"kty\":\"RSA\",\"n\":\""
            + Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(strongPub.getModulus().toByteArray())
            + "\",\"e\":\""
            + Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(strongPub.getPublicExponent().toByteArray())
            + "\"}"
            + "]}";

    String multiJwksJson =
        "{\"keys\":["
            + "{\"kty\":\"RSA\",\"kid\":\"k1\",\"alg\":\"RS256\",\"n\":\""
            + Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(strongPub.getModulus().toByteArray())
            + "\",\"e\":\""
            + Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(strongPub.getPublicExponent().toByteArray())
            + "\"},"
            + "{\"kty\":\"RSA\",\"kid\":\"k2\",\"n\":\""
            + Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(strongPub.getModulus().toByteArray())
            + "\",\"e\":\""
            + Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(strongPub.getPublicExponent().toByteArray())
            + "\"}"
            + "]}";

    Kestrel okServer =
        Kestrel.create()
            .port(0)
            .routes(
                r -> {
                  r.get("/jwks", (req, res) -> res.ok(jwksJson));
                  r.get("/jwks-multi", (req, res) -> res.ok(multiJwksJson));
                })
            .start();
    try (JwksKeySource okSource =
            new JwksKeySource(
                "http://localhost:" + okServer.actualPort() + "/jwks",
                KestrelHttpClient.create(),
                true,
                Duration.ofMinutes(5),
                Duration.ofSeconds(30),
                Clock.systemUTC());
        JwksKeySource multiSource =
            new JwksKeySource(
                "http://localhost:" + okServer.actualPort() + "/jwks-multi",
                KestrelHttpClient.create(),
                true,
                Duration.ofMinutes(5),
                Duration.ofSeconds(30),
                Clock.systemUTC())) {
      assertThat(okSource.resolveKey("weak")).isEmpty();
      assertThat(okSource.resolveKey("key-0")).isEmpty();
      assertThat(okSource.resolveKey(null)).isPresent();
      assertThat(multiSource.resolveEntry("k1").orElseThrow().alg()).isEqualTo("RS256");
      assertThat(multiSource.resolveKey(null)).isEmpty();
      try (JwtAuthenticator jwksAuth =
          JwtAuthenticator.builder()
              .jwksUri("http://localhost:" + okServer.actualPort() + "/jwks-multi")
              .build()) {
        String validRs =
            signRs256("{\"alg\":\"RS256\",\"kid\":\"k1\"}", "{\"sub\":\"u1\"}", strongKp);
        assertThat(
                jwksAuth
                    .authenticate(
                        JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + validRs)))
                    .orElseThrow()
                    .subject())
            .isEqualTo("u1");
        String wrongAlg =
            signRs256("{\"alg\":\"ES256\",\"kid\":\"k1\"}", "{\"sub\":\"u1\"}", strongKp);
        assertThatThrownBy(
                () ->
                    jwksAuth.authenticate(
                        JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + wrongAlg))))
            .isInstanceOf(UnauthorizedException.class)
            .hasMessageContaining("alg");
      }
    } finally {
      okServer.stop();
    }
  }

  @Test
  void permissionMatcherAndSecurityExceptionMapperAreConsistent() {
    assertThat(PermissionMatcher.matches("tenants:*:orders:*", "tenants:acme:orders:123:read"))
        .isTrue();
    assertThat(PermissionMatcher.matches("orders:*", "orders:read:extra")).isTrue();
    assertThat(PermissionMatcher.matches("orders", "orders:read")).isFalse();
    assertThat(PermissionMatcher.matches("orders:write", "orders:read")).isFalse();
    assertThat(PermissionMatcher.matches("orders:read", "orders")).isFalse();
    assertThat(PermissionMatcher.matches(":*", ":anything")).isFalse();
    assertThat(PermissionMatcher.matches("orders:*", "orders:")).isFalse();

    CapturingResponse res = CapturingResponse.buffering();
    KestrelRequest req = JwtAuthenticatorTest.mockRequest(java.util.Optional.empty());
    Security.exceptionMapper()
        .handle(new UnauthorizedException("internal detail: bad sig"), req, res);
    assertThat(res.statusCode()).isEqualTo(401);
    assertThat(new String(res.capturedBody(), StandardCharsets.UTF_8))
        .contains("Authentication required")
        .doesNotContain("internal detail");

    CapturingResponse forbiddenRes = CapturingResponse.buffering();
    Security.exceptionMapper()
        .handle(new ForbiddenException("missing tenant-admin role"), req, forbiddenRes);
    assertThat(forbiddenRes.statusCode()).isEqualTo(403);
    assertThat(new String(forbiddenRes.capturedBody(), StandardCharsets.UTF_8))
        .contains("Access denied")
        .doesNotContain("tenant-admin");
  }

  @Test
  void rejectsMalformedBearerHeadersAndCritJwtHeader() throws Exception {
    JwtAuthenticator auth =
        JwtAuthenticator.builder()
            .hmacSecret(SECRET)
            .clock(Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC))
            .build();
    assertThat(auth.authenticate(JwtAuthenticatorTest.mockRequest(java.util.Optional.empty())))
        .isEmpty();
    assertThat(
            auth.authenticate(JwtAuthenticatorTest.mockRequest(java.util.Optional.of("Basic abc"))))
        .isEmpty();
    assertThat(
            auth.authenticate(JwtAuthenticatorTest.mockRequest(java.util.Optional.of("BearerXYZ"))))
        .isEmpty();
    assertThatThrownBy(
            () ->
                auth.authenticate(
                    JwtAuthenticatorTest.mockRequest(java.util.Optional.of("Bearer"))))
        .isInstanceOf(UnauthorizedException.class);
    assertThatThrownBy(
            () ->
                auth.authenticate(
                    JwtAuthenticatorTest.mockRequest(java.util.Optional.of("Bearer   "))))
        .isInstanceOf(UnauthorizedException.class);
    String critJwt = signHs256("{\"alg\":\"HS256\",\"crit\":[\"exp\"]}", "{\"sub\":\"u1\"}");
    assertThatThrownBy(
            () ->
                auth.authenticate(
                    JwtAuthenticatorTest.mockRequest(java.util.Optional.of("Bearer\t" + critJwt))))
        .isInstanceOf(UnauthorizedException.class)
        .hasMessageContaining("critical");
  }

  private static String signHs256(String headerJson, String payloadJson) throws Exception {
    Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
    String signingInput =
        enc.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8))
            + "."
            + enc.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    byte[] sig = mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8));
    return signingInput + "." + enc.encodeToString(sig);
  }

  private static String signRs256(String headerJson, String payloadJson, KeyPair kp)
      throws Exception {
    Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
    String signingInput =
        enc.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8))
            + "."
            + enc.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
    Signature sig = Signature.getInstance("SHA256withRSA");
    sig.initSign(kp.getPrivate());
    sig.update(signingInput.getBytes(StandardCharsets.UTF_8));
    return signingInput + "." + enc.encodeToString(sig.sign());
  }
}
