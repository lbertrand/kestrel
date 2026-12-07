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
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.Kestrel;
import io.kestrel.httpclient.KestrelHttpClient;

import org.junit.jupiter.api.Test;

class JwksKeySourceTest {

  private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

  @Test
  void coversJwksEdgeCasesAndKeyParsing() throws Exception {
    KeyPairGenerator rsaGen = KeyPairGenerator.getInstance("RSA");
    rsaGen.initialize(2048);
    KeyPair rsaKp = rsaGen.generateKeyPair();
    String singleRsa = singleRsaJwk((RSAPublicKey) rsaKp.getPublic());

    AtomicInteger statusRef = new AtomicInteger(500);
    AtomicReference<String> bodyRef = new AtomicReference<>("error");
    AtomicInteger fetches = new AtomicInteger();

    Kestrel server =
        Kestrel.create()
            .routes(
                r ->
                    r.get(
                        "/jwks",
                        (req, res) -> {
                          fetches.incrementAndGet();
                          res.status(statusRef.get()).send(bodyRef.get());
                        }))
            .build();
    server.start(0);
    try {
      verifyJwksBehaviors(
          "http://127.0.0.1:" + server.actualPort() + "/jwks",
          rsaKp,
          singleRsa,
          statusRef,
          bodyRef,
          fetches);
    } finally {
      server.stop();
    }
  }

  private static void verifyJwksBehaviors(
      String uri,
      KeyPair rsaKp,
      String singleRsa,
      AtomicInteger statusRef,
      AtomicReference<String> bodyRef,
      AtomicInteger fetches)
      throws Exception {
    try (JwtAuthenticator failingAuth =
            JwtAuthenticator.builder()
                .jwksUri(uri)
                .jwksRefreshCooldown(Duration.ZERO)
                .httpClient(KestrelHttpClient.create())
                .build();
        JwksKeySource cooldownSource =
            new JwksKeySource(
                uri,
                KestrelHttpClient.create(),
                Duration.ofMinutes(5),
                Duration.ofMinutes(5),
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        JwksKeySource zeroCooldownSource =
            new JwksKeySource(
                uri,
                KestrelHttpClient.create(),
                Duration.ofMinutes(5),
                Duration.ZERO,
                Clock.systemUTC())) {
      String tokenNoKid = signRsa("{\"alg\":\"RS256\"}", "{\"sub\":\"u1\"}", rsaKp);
      assertThatThrownBy(
              () ->
                  failingAuth.authenticate(
                      JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + tokenNoKid))))
          .isInstanceOf(UnauthorizedException.class);

      statusRef.set(200);
      bodyRef.set("{}");
      assertThat(cooldownSource.resolveKey("missing")).isEmpty();

      bodyRef.set(
          "{\"keys\":[\"bad\",{},{\"kty\":\"oct\"},{\"kty\":\"RSA\"},"
              + "{\"kty\":\"EC\",\"crv\":\"P-384\"},{\"kty\":\"OKP\",\"crv\":\"Ed448\"},"
              + "{\"kty\":\"OKP\",\"crv\":\"Ed25519\",\"x\":\"\"},"
              + "{\"kty\":\"RSA\",\"n\":\"***\",\"e\":\"AQAB\"},"
              + singleRsa
              + "]}");
      int before = fetches.get();
      assertThat(cooldownSource.resolveKey("missing")).isEmpty();
      assertThat(fetches.get()).isEqualTo(before);
      assertThat(zeroCooldownSource.resolveKey(null)).isPresent();
      assertThat(zeroCooldownSource.resolveKey("unknown")).isEmpty();
      assertThat(
              failingAuth
                  .authenticate(
                      JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + tokenNoKid)))
                  .orElseThrow()
                  .subject())
          .isEqualTo("u1");
    }
  }

  private static String singleRsaJwk(RSAPublicKey rsaPub) {
    return """
        {"kty":"RSA","n":"%s","e":"%s"}"""
        .formatted(
            URL_ENCODER.encodeToString(rsaPub.getModulus().toByteArray()),
            URL_ENCODER.encodeToString(rsaPub.getPublicExponent().toByteArray()));
  }

  private static String signRsa(String headerJson, String payloadJson, KeyPair kp)
      throws Exception {
    String input = encode(headerJson) + "." + encode(payloadJson);
    Signature sig = Signature.getInstance("SHA256withRSA");
    sig.initSign(kp.getPrivate());
    sig.update(input.getBytes(StandardCharsets.UTF_8));
    return input + "." + URL_ENCODER.encodeToString(sig.sign());
  }

  private static String encode(String json) {
    return URL_ENCODER.encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }
}
