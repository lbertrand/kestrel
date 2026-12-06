package io.kestrel.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.EdECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import io.kestrel.Config;
import io.kestrel.Kestrel;
import io.kestrel.KestrelRequest;

import org.junit.jupiter.api.Test;

class JwtAuthenticatorTest {

  private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
  private static final String SECRET = "kestrel-super-secret-hmac-key-32b!";
  private static final Instant NOW = Instant.parse("2026-11-26T12:00:00Z");
  private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

  @Test
  void verifiesHs256ClaimsRolesScopesAndFromConfig() throws Exception {
    Config cfg =
        key ->
            switch (key) {
              case "jwt.secret" -> Optional.of(SECRET);
              case "jwt.issuer" -> Optional.of("https://auth.kestrel.io");
              case "jwt.audience" -> Optional.of("kestrel-api");
              case "jwt.roles-claim" -> Optional.of("realm_access.roles");
              case "jwt.clock-skew" -> Optional.of("PT10S");
              default -> Optional.empty();
            };

    try (JwtAuthenticator auth = JwtAuthenticator.fromConfig(cfg, "jwt")) {
      assertThat(auth.authenticate(mockRequest(Optional.empty()))).isEmpty();
      assertThat(auth.authenticate(mockRequest(Optional.of("Basic abc")))).isEmpty();
      assertThatThrownBy(() -> auth.authenticate(mockRequest(Optional.of("Bearer "))))
          .isInstanceOf(UnauthorizedException.class);

      String token =
          signHs256(
              """
              {"alg":"HS256","typ":"JWT"}""",
              """
              {"sub":"alice","iss":"https://auth.kestrel.io","aud":["other","kestrel-api"],"exp":%d,"nbf":%d,"realm_access":{"roles":["ADMIN"]},"scope":"orders:read orders:write"}"""
                  .formatted(
                      Instant.now().plusSeconds(300).getEpochSecond(),
                      Instant.now().minusSeconds(60).getEpochSecond()),
              SECRET);

      Principal principal =
          auth.authenticate(mockRequest(Optional.of("Bearer " + token))).orElseThrow();
      assertThat(principal.subject()).isEqualTo("alice");
      assertThat(principal.roles()).containsExactly("ADMIN");
      assertThat(principal.permissions()).containsExactlyInAnyOrder("orders:read", "orders:write");
    }
  }

  @Test
  void rejectsInvalidTokensAlgNoneExpiredNbfIssuerAndAudience() throws Exception {
    JwtAuthenticator auth =
        JwtAuthenticator.builder()
            .hmacSecret(SECRET)
            .issuer("https://issuer")
            .audience("api")
            .clock(FIXED_CLOCK)
            .clockSkew(Duration.ofSeconds(5))
            .rolePermissionResolver(RolePermissionResolver.of(Map.of("USER", Set.of("items:read"))))
            .build();

    assertThatThrownBy(() -> auth.authenticate(mockRequest(Optional.of("Bearer not-a-jwt"))))
        .isInstanceOf(UnauthorizedException.class);

    String algNone = encode("{\"alg\":\"none\"}") + "." + encode("{\"sub\":\"a\"}") + ".sig";
    assertThatThrownBy(() -> auth.authenticate(mockRequest(Optional.of("Bearer " + algNone))))
        .isInstanceOf(UnauthorizedException.class);

    String expired =
        signHs256(
            "{\"alg\":\"HS256\"}",
            "{\"sub\":\"a\",\"iss\":\"https://issuer\",\"aud\":\"api\",\"exp\":"
                + NOW.minusSeconds(10).getEpochSecond()
                + "}",
            SECRET);
    assertThatThrownBy(() -> auth.authenticate(mockRequest(Optional.of("Bearer " + expired))))
        .isInstanceOf(UnauthorizedException.class)
        .hasMessageContaining("expired");

    String futureNbf =
        signHs256(
            "{\"alg\":\"HS256\"}",
            "{\"sub\":\"a\",\"iss\":\"https://issuer\",\"aud\":\"api\",\"nbf\":"
                + NOW.plusSeconds(30).getEpochSecond()
                + "}",
            SECRET);
    assertThatThrownBy(() -> auth.authenticate(mockRequest(Optional.of("Bearer " + futureNbf))))
        .isInstanceOf(UnauthorizedException.class)
        .hasMessageContaining("not yet valid");

    String badIssuer =
        signHs256(
            "{\"alg\":\"HS256\"}", "{\"sub\":\"a\",\"iss\":\"wrong\",\"aud\":\"api\"}", SECRET);
    assertThatThrownBy(() -> auth.authenticate(mockRequest(Optional.of("Bearer " + badIssuer))))
        .isInstanceOf(UnauthorizedException.class)
        .hasMessageContaining("issuer");

    String badAudience =
        signHs256(
            "{\"alg\":\"HS256\"}",
            "{\"sub\":\"a\",\"iss\":\"https://issuer\",\"aud\":\"wrong\"}",
            SECRET);
    assertThatThrownBy(() -> auth.authenticate(mockRequest(Optional.of("Bearer " + badAudience))))
        .isInstanceOf(UnauthorizedException.class)
        .hasMessageContaining("audience");

    String validSingleAud =
        signHs256(
            "{\"alg\":\"HS256\"}",
            "{\"sub\":\"a\",\"iss\":\"https://issuer\",\"aud\":\"api\",\"roles\":[\"USER\"]}",
            SECRET);
    Principal p =
        auth.authenticate(mockRequest(Optional.of("Bearer " + validSingleAud))).orElseThrow();
    assertThat(p.hasPermission("items:read")).isTrue();

    // Deeply nested JSON header must be rejected cleanly before causing StackOverflowError
    String nested = "[".repeat(40) + "]".repeat(40);
    String nestedHeader =
        java.util.Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(("{\"alg\":" + nested + "}").getBytes(StandardCharsets.UTF_8));
    assertThatThrownBy(
            () ->
                auth.authenticate(mockRequest(Optional.of("Bearer " + nestedHeader + ".e30.sig"))))
        .isInstanceOf(UnauthorizedException.class);
  }

  @Test
  void verifiesRsaEcAndEdDsaViaLiveJwksWithRotation() throws Exception {
    KeyPairGenerator rsaGen = KeyPairGenerator.getInstance("RSA");
    rsaGen.initialize(2048);
    KeyPair rsaKp = rsaGen.generateKeyPair();

    KeyPairGenerator ecGen = KeyPairGenerator.getInstance("EC");
    ecGen.initialize(new ECGenParameterSpec("secp256r1"));
    KeyPair ecKp = ecGen.generateKeyPair();

    KeyPairGenerator edGen = KeyPairGenerator.getInstance("Ed25519");
    KeyPair edKp = edGen.generateKeyPair();

    AtomicInteger phase = new AtomicInteger(1);
    Kestrel jwksServer =
        Kestrel.create()
            .routes(
                r ->
                    r.get(
                        "/.well-known/jwks.json",
                        (req, res) -> {
                          String json =
                              phase.get() == 1
                                  ? jwksJson(rsaJwk("rsa-1", (RSAPublicKey) rsaKp.getPublic()))
                                  : jwksJson(
                                      rsaJwk("rsa-1", (RSAPublicKey) rsaKp.getPublic()),
                                      ecJwk("ec-1", (ECPublicKey) ecKp.getPublic()),
                                      edJwk("ed-1", (EdECPublicKey) edKp.getPublic()));
                          res.status(200).header("Content-Type", "application/json").send(json);
                        }))
            .build();
    jwksServer.start(0);

    try (JwtAuthenticator auth =
        JwtAuthenticator.builder()
            .jwksUri("http://localhost:" + jwksServer.actualPort() + "/.well-known/jwks.json")
            .jwksCacheTtl(Duration.ofMinutes(5))
            .jwksRefreshCooldown(Duration.ZERO)
            .build()) {
      String rsaToken =
          signAsymmetric(
              "{\"alg\":\"RS256\",\"kid\":\"rsa-1\"}",
              "{\"sub\":\"rsa-user\"}",
              "SHA256withRSA",
              rsaKp.getPrivate());
      assertThat(
              auth.authenticate(mockRequest(Optional.of("Bearer " + rsaToken)))
                  .orElseThrow()
                  .subject())
          .isEqualTo("rsa-user");

      phase.set(2);
      String ecToken =
          signAsymmetric(
              "{\"alg\":\"ES256\",\"kid\":\"ec-1\"}",
              "{\"sub\":\"ec-user\"}",
              "SHA256withECDSAinP1363Format",
              ecKp.getPrivate());
      assertThat(
              auth.authenticate(mockRequest(Optional.of("Bearer " + ecToken)))
                  .orElseThrow()
                  .subject())
          .isEqualTo("ec-user");

      String edToken =
          signAsymmetric(
              "{\"alg\":\"EdDSA\",\"kid\":\"ed-1\"}",
              "{\"sub\":\"ed-user\"}",
              "Ed25519",
              edKp.getPrivate());
      assertThat(
              auth.authenticate(mockRequest(Optional.of("Bearer " + edToken)))
                  .orElseThrow()
                  .subject())
          .isEqualTo("ed-user");
    } finally {
      jwksServer.stop();
    }
  }

  @Test
  void coversStaticPublicKeyBuilderValidationAndErrorBranches() throws Exception {
    assertThatThrownBy(() -> JwtAuthenticator.builder().build())
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> JwtAuthenticator.builder().hmacSecret("   "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtAuthenticator.builder().jwksUri(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtAuthenticator.builder().clockSkew(Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtAuthenticator.builder().jwksCacheTtl(Duration.ZERO))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtAuthenticator.builder().jwksRefreshCooldown(Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);

    KeyPairGenerator rsaGen = KeyPairGenerator.getInstance("RSA");
    rsaGen.initialize(2048);
    KeyPair rsaKp = rsaGen.generateKeyPair();
    JwtAuthenticator auth =
        JwtAuthenticator.builder().publicKey(rsaKp.getPublic()).permissionsClaim("perms").build();
    auth.start();
    try {
      String token =
          signAsymmetric(
              "{\"alg\":\"RS256\"}",
              "{\"sub\":\"rsa-user\",\"roles\":\"ADMIN\",\"perms\":[\"orders:read\"]}",
              "SHA256withRSA",
              rsaKp.getPrivate());
      Principal principal =
          auth.authenticate(mockRequest(Optional.of("Bearer " + token))).orElseThrow();
      assertThat(principal.roles()).containsExactly("ADMIN");
      assertThat(principal.permissions()).containsExactly("orders:read");

      String missingSub =
          signAsymmetric("{\"alg\":\"RS256\"}", "{}", "SHA256withRSA", rsaKp.getPrivate());
      assertThatThrownBy(() -> auth.authenticate(mockRequest(Optional.of("Bearer " + missingSub))))
          .isInstanceOf(UnauthorizedException.class);
      String hsToken =
          signHs256("{\"alg\":\"HS256\"}", "{\"sub\":\"u\"}", "secret-key-32-bytes-long-enough!!");
      assertThatThrownBy(() -> auth.authenticate(mockRequest(Optional.of("Bearer " + hsToken))))
          .isInstanceOf(UnauthorizedException.class);
      String unknownAlg =
          signAsymmetric(
              "{\"alg\":\"RS512\"}", "{\"sub\":\"u\"}", "SHA256withRSA", rsaKp.getPrivate());
      assertThatThrownBy(() -> auth.authenticate(mockRequest(Optional.of("Bearer " + unknownAlg))))
          .isInstanceOf(UnauthorizedException.class);
    } finally {
      auth.stop(Duration.ofSeconds(1));
    }
  }

  private static String signHs256(String headerJson, String payloadJson, String secret)
      throws Exception {
    String input = encode(headerJson) + "." + encode(payloadJson);
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    return input
        + "."
        + URL_ENCODER.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.UTF_8)));
  }

  private static String signAsymmetric(
      String headerJson, String payloadJson, String jcaAlg, PrivateKey key) throws Exception {
    String input = encode(headerJson) + "." + encode(payloadJson);
    Signature sig = Signature.getInstance(jcaAlg);
    sig.initSign(key);
    sig.update(input.getBytes(StandardCharsets.UTF_8));
    return input + "." + URL_ENCODER.encodeToString(sig.sign());
  }

  private static String encode(String json) {
    return URL_ENCODER.encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }

  private static String jwksJson(String... keys) {
    return "{\"keys\":[" + String.join(",", keys) + "]}";
  }

  private static String rsaJwk(String kid, RSAPublicKey pub) {
    return """
        {"kty":"RSA","kid":"%s","n":"%s","e":"%s"}"""
        .formatted(kid, unsignedUrl(pub.getModulus()), unsignedUrl(pub.getPublicExponent()));
  }

  private static String ecJwk(String kid, ECPublicKey pub) {
    return """
        {"kty":"EC","crv":"P-256","kid":"%s","x":"%s","y":"%s"}"""
        .formatted(
            kid,
            unsignedUrlFixed(pub.getW().getAffineX(), 32),
            unsignedUrlFixed(pub.getW().getAffineY(), 32));
  }

  private static String edJwk(String kid, EdECPublicKey pub) {
    byte[] y = unsignedBytes(pub.getPoint().getY(), 32);
    byte[] littleEndian = new byte[32];
    for (int i = 0; i < 32; i++) {
      littleEndian[i] = y[31 - i];
    }
    if (pub.getPoint().isXOdd()) {
      littleEndian[31] |= (byte) 0x80;
    }
    return """
        {"kty":"OKP","crv":"Ed25519","kid":"%s","x":"%s"}"""
        .formatted(kid, URL_ENCODER.encodeToString(littleEndian));
  }

  private static String unsignedUrl(BigInteger val) {
    byte[] bytes = val.toByteArray();
    if (bytes.length > 1 && bytes[0] == 0) {
      byte[] trimmed = new byte[bytes.length - 1];
      System.arraycopy(bytes, 1, trimmed, 0, trimmed.length);
      bytes = trimmed;
    }
    return URL_ENCODER.encodeToString(bytes);
  }

  private static String unsignedUrlFixed(BigInteger val, int len) {
    return URL_ENCODER.encodeToString(unsignedBytes(val, len));
  }

  private static byte[] unsignedBytes(BigInteger val, int len) {
    byte[] src = val.toByteArray();
    byte[] dst = new byte[len];
    int copyLen = Math.min(src.length, len);
    int srcPos = Math.max(0, src.length - len);
    int dstPos = len - copyLen;
    System.arraycopy(src, srcPos, dst, dstPos, copyLen);
    return dst;
  }

  static KestrelRequest mockRequest(Optional<String> authHeader) {
    return new KestrelRequest() {
      @Override
      public <T> T body(io.kestrel.media.MediaReader<T> reader) {
        throw new UnsupportedOperationException();
      }

      @Override
      public String body() {
        return "";
      }

      @Override
      public java.io.InputStream inputStream() {
        return java.io.InputStream.nullInputStream();
      }

      @Override
      public Optional<String> pathParam(String name) {
        return Optional.empty();
      }

      @Override
      public <T> Optional<T> pathParam(String name, Class<T> type) {
        return Optional.empty();
      }

      @Override
      public Optional<String> queryParam(String name) {
        return Optional.empty();
      }

      @Override
      public <T> Optional<T> queryParam(String name, Class<T> type) {
        return Optional.empty();
      }

      @Override
      public List<String> queryParams(String name) {
        return List.of();
      }

      @Override
      public Optional<String> header(String name) {
        return "Authorization".equalsIgnoreCase(name) ? authHeader : Optional.empty();
      }

      @Override
      public List<String> headers(String name) {
        return header(name).map(List::of).orElse(List.of());
      }

      @Override
      public Map<String, List<String>> headers() {
        return authHeader.map(v -> Map.of("Authorization", List.of(v))).orElse(Map.of());
      }

      @Override
      public Optional<String> cookie(String name) {
        return Optional.empty();
      }

      @Override
      public <T> Optional<T> header(String name, Class<T> type) {
        return Optional.empty();
      }

      @Override
      public <T> Optional<T> cookie(String name, Class<T> type) {
        return Optional.empty();
      }

      @Override
      public Map<String, List<String>> cookies() {
        return Map.of();
      }

      @Override
      public String method() {
        return "GET";
      }

      @Override
      public String path() {
        return "/";
      }

      @Override
      public String uri() {
        return "/";
      }
    };
  }
}
