package io.kestrel.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import javax.crypto.Mac;
import javax.crypto.SecretKey;

/**
 * Zero-reflection JWT JWS signature verifier supporting {@code HS256}, {@code RS256}, {@code
 * ES256}, and {@code EdDSA} via standard JDK {@code java.security} / {@code javax.crypto}.
 */
final class JwtSignatureVerifier {

  private JwtSignatureVerifier() {}

  static boolean verify(
      String algorithm, byte[] signingInput, byte[] signatureBytes, Key verificationKey) {
    if (algorithm == null || "none".equalsIgnoreCase(algorithm) || verificationKey == null) {
      return false;
    }
    return switch (algorithm) {
      case "HS256" -> verifyHmac(signingInput, signatureBytes, verificationKey);
      case "RS256" ->
          verifyAsymmetric("SHA256withRSA", signingInput, signatureBytes, verificationKey);
      case "ES256" ->
          verifyAsymmetric(
              "SHA256withECDSAinP1363Format", signingInput, signatureBytes, verificationKey);
      case "EdDSA" -> verifyAsymmetric("Ed25519", signingInput, signatureBytes, verificationKey);
      default -> false;
    };
  }

  static byte[] utf8(String value) {
    return value.getBytes(StandardCharsets.UTF_8);
  }

  private static boolean verifyHmac(byte[] data, byte[] signature, Key key) {
    if (!(key instanceof SecretKey secretKey)) {
      return false;
    }
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(secretKey);
      byte[] expected = mac.doFinal(data);
      return MessageDigest.isEqual(expected, signature);
    } catch (GeneralSecurityException e) {
      return false;
    }
  }

  private static boolean verifyAsymmetric(String jcaAlg, byte[] data, byte[] signature, Key key) {
    if (!(key instanceof PublicKey publicKey)) {
      return false;
    }
    try {
      Signature sig = Signature.getInstance(jcaAlg);
      sig.initVerify(publicKey);
      sig.update(data);
      return sig.verify(signature);
    } catch (GeneralSecurityException e) {
      return false;
    }
  }
}
