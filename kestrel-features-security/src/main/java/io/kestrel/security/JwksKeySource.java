package io.kestrel.security;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.EdECPoint;
import java.security.spec.EdECPublicKeySpec;
import java.security.spec.NamedParameterSpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;

import io.kestrel.httpclient.HttpClientResponse;
import io.kestrel.httpclient.KestrelHttpClient;

import org.jspecify.annotations.Nullable;

/**
 * Virtual-thread-safe JWKS key fetcher and cache backed by {@link KestrelHttpClient} and {@link
 * ReentrantLock} (zero {@code synchronized} pinning).
 */
final class JwksKeySource implements AutoCloseable {

  private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

  private final String jwksUri;
  private final KestrelHttpClient httpClient;
  private final Duration cacheTtl;
  private final Duration refreshCooldown;
  private final Clock clock;
  private final ReentrantLock lock = new ReentrantLock();
  private final AtomicReference<CachedKeys> cache = new AtomicReference<>(CachedKeys.EMPTY);

  JwksKeySource(
      String jwksUri,
      KestrelHttpClient httpClient,
      Duration cacheTtl,
      Duration refreshCooldown,
      Clock clock) {
    this.jwksUri = Objects.requireNonNull(jwksUri, "jwksUri must not be null");
    this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
    this.cacheTtl = cacheTtl;
    this.refreshCooldown = refreshCooldown;
    this.clock = clock;
  }

  Optional<PublicKey> resolveKey(@Nullable String kid) {
    CachedKeys current = cache.get();
    Instant now = clock.instant();
    if (!current.isExpired(now)) {
      Optional<PublicKey> match = findKey(current.keys(), kid);
      if (match.isPresent()) {
        return match;
      }
      if (!current.canRefreshUnknownKid(now, refreshCooldown)) {
        return Optional.empty();
      }
    }
    CachedKeys refreshed = refreshKeys(now);
    return findKey(refreshed.keys(), kid);
  }

  private CachedKeys refreshKeys(Instant now) {
    lock.lock();
    try {
      CachedKeys current = cache.get();
      if (!current.isExpired(now) && !current.canRefreshUnknownKid(now, refreshCooldown)) {
        return current;
      }
      HttpClientResponse<String> response = httpClient.get(jwksUri).exchange();
      if (!response.isSuccessful() || response.body() == null) {
        throw new UnauthorizedException("JWKS endpoint returned HTTP " + response.status());
      }
      Map<String, @Nullable Object> doc = JwtJsonParser.parseObject(response.body());
      Map<String, PublicKey> parsed = parseKeys(doc);
      CachedKeys updated = new CachedKeys(parsed, now.plus(cacheTtl), now);
      cache.set(updated);
      return updated;
    } finally {
      lock.unlock();
    }
  }

  private static Optional<PublicKey> findKey(Map<String, PublicKey> keys, @Nullable String kid) {
    if (keys.isEmpty()) {
      return Optional.empty();
    }
    if (kid != null && !kid.isBlank()) {
      return Optional.ofNullable(keys.get(kid));
    }
    return keys.size() == 1 ? Optional.of(keys.values().iterator().next()) : Optional.empty();
  }

  @SuppressWarnings("unchecked")
  private static Map<String, PublicKey> parseKeys(Map<String, @Nullable Object> doc) {
    Object keysObj = doc.get("keys");
    if (!(keysObj instanceof List<?> rawList)) {
      return Map.of();
    }
    Map<String, PublicKey> result = new LinkedHashMap<>();
    int fallbackIndex = 0;
    for (Object item : rawList) {
      if (!(item instanceof Map<?, ?> rawMap)) {
        continue;
      }
      Map<String, @Nullable Object> jwk = (Map<String, @Nullable Object>) rawMap;
      Optional<PublicKey> key = toPublicKey(jwk);
      if (key.isPresent()) {
        String kid =
            jwk.get("kid") instanceof String s && !s.isBlank() ? s : "key-" + fallbackIndex;
        result.put(kid, key.get());
        fallbackIndex++;
      }
    }
    return Map.copyOf(result);
  }

  private static Optional<PublicKey> toPublicKey(Map<String, @Nullable Object> jwk) {
    if (!(jwk.get("kty") instanceof String kty)) {
      return Optional.empty();
    }
    try {
      return switch (kty) {
        case "RSA" -> buildRsaKey(jwk);
        case "EC" -> buildEcKey(jwk);
        case "OKP" -> buildOkpKey(jwk);
        default -> Optional.empty();
      };
    } catch (GeneralSecurityException | IllegalArgumentException e) {
      return Optional.empty();
    }
  }

  private static Optional<PublicKey> buildRsaKey(Map<String, @Nullable Object> jwk)
      throws GeneralSecurityException {
    if (!(jwk.get("n") instanceof String modulusEncoded)
        || !(jwk.get("e") instanceof String exponentEncoded)) {
      return Optional.empty();
    }
    BigInteger modulus = new BigInteger(1, URL_DECODER.decode(modulusEncoded));
    BigInteger exponent = new BigInteger(1, URL_DECODER.decode(exponentEncoded));
    return Optional.of(
        KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(modulus, exponent)));
  }

  private static Optional<PublicKey> buildEcKey(Map<String, @Nullable Object> jwk)
      throws GeneralSecurityException {
    if (!"P-256".equals(jwk.get("crv"))
        || !(jwk.get("x") instanceof String coordX)
        || !(jwk.get("y") instanceof String coordY)) {
      return Optional.empty();
    }
    AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
    params.init(new ECGenParameterSpec("secp256r1"));
    ECParameterSpec spec = params.getParameterSpec(ECParameterSpec.class);
    ECPoint point =
        new ECPoint(
            new BigInteger(1, URL_DECODER.decode(coordX)),
            new BigInteger(1, URL_DECODER.decode(coordY)));
    return Optional.of(
        KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, spec)));
  }

  private static Optional<PublicKey> buildOkpKey(Map<String, @Nullable Object> jwk)
      throws GeneralSecurityException {
    if (!"Ed25519".equals(jwk.get("crv")) || !(jwk.get("x") instanceof String coordX)) {
      return Optional.empty();
    }
    byte[] raw = URL_DECODER.decode(coordX);
    if (raw.length == 0) {
      return Optional.empty();
    }
    boolean oddBit = (raw[raw.length - 1] & 0x80) != 0;
    byte[] reversed = new byte[raw.length];
    for (int i = 0; i < raw.length; i++) {
      reversed[i] = raw[raw.length - 1 - i];
    }
    reversed[0] &= 0x7F;
    EdECPoint point = new EdECPoint(oddBit, new BigInteger(1, reversed));
    return Optional.of(
        KeyFactory.getInstance("Ed25519")
            .generatePublic(new EdECPublicKeySpec(NamedParameterSpec.ED25519, point)));
  }

  @Override
  public void close() {
    httpClient.close();
  }

  private record CachedKeys(Map<String, PublicKey> keys, Instant expiresAt, Instant fetchedAt) {

    static final CachedKeys EMPTY = new CachedKeys(Map.of(), Instant.EPOCH, Instant.EPOCH);

    boolean isExpired(Instant now) {
      return !now.isBefore(expiresAt);
    }

    boolean canRefreshUnknownKid(Instant now, Duration cooldown) {
      return !now.isBefore(fetchedAt.plus(cooldown));
    }
  }
}
