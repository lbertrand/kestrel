package io.kestrel.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

class JwtClaimValidationTest {

  private static final String SECRET = "kestrel-claim-validation-secret-32b!";
  private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

  @Test
  void coversMalformedHeadersAndInvalidTokens() throws Exception {
    assertThatThrownBy(() -> JwtAuthenticator.builder().hmacSecret(new byte[0]))
        .isInstanceOf(IllegalArgumentException.class);

    JwtAuthenticator auth = buildAuthenticator();
    assertThat(auth.authenticate(JwtAuthenticatorTest.mockRequest(Optional.of("Basic abc"))))
        .isEmpty();
    assertThatThrownBy(
            () -> auth.authenticate(JwtAuthenticatorTest.mockRequest(Optional.of("Bearer"))))
        .isInstanceOf(UnauthorizedException.class);
    assertThatThrownBy(
            () -> auth.authenticate(JwtAuthenticatorTest.mockRequest(Optional.of("Bearer   "))))
        .isInstanceOf(UnauthorizedException.class);

    for (String bad :
        new String[] {
          "only.two",
          "a..c",
          "!!!.bbb.ccc",
          encode("not-json") + "." + encode("{}") + ".sig",
          signHs256("{\"alg\":\"HS256\"}", "not-json", SECRET),
          signHs256("{\"alg\":\"none\"}", "{\"sub\":\"u\"}", SECRET)
        }) {
      assertThatThrownBy(
              () ->
                  auth.authenticate(JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + bad))))
          .isInstanceOf(UnauthorizedException.class);
    }
  }

  @Test
  void coversClaimValidationAndKeyMismatchBranches() throws Exception {
    JwtAuthenticator auth = buildAuthenticator();
    for (String bad :
        new String[] {
          signHs256(
              "{\"alg\":\"HS256\"}",
              "{\"sub\":\"u\",\"iss\":\"https://issuer.example\",\"aud\":\"orders-api\",\"nbf\":2000000000}",
              SECRET),
          signHs256(
              "{\"alg\":\"HS256\"}",
              "{\"sub\":\"u\",\"iss\":\"https://issuer.example\",\"aud\":123}",
              SECRET),
          signHs256(
              "{\"alg\":\"HS256\"}",
              "{\"sub\":\"u\",\"iss\":\"https://issuer.example\",\"aud\":[\"other\"]}",
              SECRET),
          signHs256(
              "{\"alg\":\"HS256\"}",
              "{\"sub\":\"u\",\"iss\":\"https://wrong\",\"aud\":\"orders-api\"}",
              SECRET)
        }) {
      assertThatThrownBy(
              () ->
                  auth.authenticate(JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + bad))))
          .isInstanceOf(UnauthorizedException.class);
    }

    KeyPairGenerator rsaGen = KeyPairGenerator.getInstance("RSA");
    rsaGen.initialize(2048);
    KeyPair rsaKp = rsaGen.generateKeyPair();
    String rsaHeaderAndPayload = encode("{\"alg\":\"RS256\"}") + "." + encode("{\"sub\":\"u\"}");
    Signature sig = Signature.getInstance("SHA256withRSA");
    sig.initSign(rsaKp.getPrivate());
    sig.update(rsaHeaderAndPayload.getBytes(StandardCharsets.UTF_8));
    String rsaToken = rsaHeaderAndPayload + "." + URL_ENCODER.encodeToString(sig.sign());
    assertThatThrownBy(
            () ->
                auth.authenticate(
                    JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + rsaToken))))
        .isInstanceOf(UnauthorizedException.class);

    String nestedOk =
        signHs256(
            "{\"alg\":\"HS256\"}",
            "{\"sub\":\"alice\",\"iss\":\"https://issuer.example\",\"aud\":\"orders-api\","
                + "\"realm\":\"not-a-map\",\"scope\":\"   \",\"extra\":null}",
            SECRET);
    Principal principal =
        auth.authenticate(JwtAuthenticatorTest.mockRequest(Optional.of("Bearer " + nestedOk)))
            .orElseThrow();
    assertThat(principal.roles()).isEmpty();
    assertThat(principal.permissions()).isEmpty();
    assertThat(principal.claims()).doesNotContainKey("extra");
  }

  private static JwtAuthenticator buildAuthenticator() {
    return JwtAuthenticator.builder()
        .hmacSecret(SECRET)
        .issuer("https://issuer.example")
        .audience("orders-api")
        .rolesClaim("realm.roles")
        .clock(Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC))
        .build();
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

  private static String encode(String json) {
    return URL_ENCODER.encodeToString(json.getBytes(StandardCharsets.UTF_8));
  }
}
