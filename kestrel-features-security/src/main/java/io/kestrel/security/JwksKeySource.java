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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicReference;

import io.kestrel.httpclient.HttpClientException;
import io.kestrel.httpclient.HttpClientResponse;
import io.kestrel.httpclient.KestrelHttpClient;

import org.jspecify.annotations.Nullable;

/**
 * Virtual-thread-safe JWKS key fetcher and cache backed by {@link KestrelHttpClient} with
 * singleflight request coalescing (zero {@code synchronized} pinning).
 */
final class JwksKeySource implements AutoCloseable {

  private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

  private static final int MAX_JWKS_KEYS = 256;
  private static final int MIN_RSA_KEY_BITS = 2048;

  private final String jwksUri;
  private final KestrelHttpClient httpClient;
  private final boolean ownsHttpClient;
  private final Duration cacheTtl;
  private final Duration refreshCooldown;
  private final Clock clock;
  private final AtomicReference<CachedKeys> cache = new AtomicReference<>(CachedKeys.EMPTY);
  private final AtomicReference<@Nullable Instant> lastFailureAt = new AtomicReference<>();
  private final AtomicReference<@Nullable CompletableFuture<CachedKeys>> inFlight =
      new AtomicReference<>();

  JwksKeySource(
      String jwksUri,
      KestrelHttpClient httpClient,
      Duration cacheTtl,
      Duration refreshCooldown,
      Clock clock) {
    this(jwksUri, httpClient, true, cacheTtl, refreshCooldown, clock);
  }

  JwksKeySource(
      String jwksUri,
      KestrelHttpClient httpClient,
      boolean ownsHttpClient,
      Duration cacheTtl,
      Duration refreshCooldown,
      Clock clock) {
    this.jwksUri = Objects.requireNonNull(jwksUri, "jwksUri must not be null");
    this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
    this.ownsHttpClient = ownsHttpClient;
    this.cacheTtl = cacheTtl;
    this.refreshCooldown = refreshCooldown;
    this.clock = clock;
  }

  Optional<PublicKey> resolveKey(@Nullable String kid) {
    return resolveEntry(kid).map(JwkEntry::key);
  }

  Optional<JwkEntry> resolveEntry(@Nullable String kid) {
    CachedKeys current = cache.get();
    Instant now = clock.instant();
    if (!current.isExpired(now)) {
      Optional<JwkEntry> match = findEntry(current, kid);
      if (match.isPresent()) {
        return match;
      }
      if (!current.canRefreshUnknownKid(now, refreshCooldown)) {
        return Optional.empty();
      }
    }
    CachedKeys refreshed = refreshKeys(kid);
    return findEntry(refreshed, kid);
  }

  private CachedKeys refreshKeys(@Nullable String kid) {
    while (true) {
      CachedKeys current = cache.get();
      Instant now = clock.instant();
      if (!current.isExpired(now)
          && (findEntry(current, kid).isPresent()
              || !current.canRefreshUnknownKid(now, refreshCooldown))) {
        return current;
      }
      Instant failedAt = lastFailureAt.get();
      if (failedAt != null && now.isBefore(failedAt.plus(refreshCooldown))) {
        throw new UnauthorizedException("JWKS refresh failed recently; in cooldown");
      }
      CompletableFuture<CachedKeys> existing = inFlight.get();
      if (existing != null) {
        return awaitInFlight(existing);
      }
      CompletableFuture<CachedKeys> created = new CompletableFuture<>();
      if (inFlight.compareAndSet(null, created)) {
        return executeFetch(created);
      }
    }
  }

  private CachedKeys executeFetch(CompletableFuture<CachedKeys> created) {
    try {
      HttpClientResponse<String> response = httpClient.get(jwksUri).exchange();
      if (!response.isSuccessful() || response.body() == null) {
        throw new UnauthorizedException("JWKS endpoint unavailable");
      }
      Map<String, @Nullable Object> doc = JwtJsonParser.parseObject(response.body());
      CachedKeys updated = parseKeys(doc, clock.instant(), cacheTtl);
      lastFailureAt.set(null);
      cache.set(updated);
      created.complete(updated);
      return updated;
    } catch (UnauthorizedException ex) {
      lastFailureAt.set(clock.instant());
      created.completeExceptionally(ex);
      throw ex;
    } catch (HttpClientException | IllegalArgumentException ex) {
      lastFailureAt.set(clock.instant());
      UnauthorizedException wrapped =
          new UnauthorizedException("Failed to fetch or parse JWKS keys", ex);
      created.completeExceptionally(wrapped);
      throw wrapped;
    } catch (Throwable ex) {
      lastFailureAt.set(clock.instant());
      created.completeExceptionally(ex);
      throw ex;
    } finally {
      inFlight.compareAndSet(created, null);
    }
  }

  private static CachedKeys awaitInFlight(CompletableFuture<CachedKeys> future) {
    try {
      return future.get();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new UnauthorizedException("Interrupted while waiting for JWKS refresh", e);
    } catch (ExecutionException e) {
      Throwable cause = e.getCause();
      if (cause instanceof UnauthorizedException unauthorized) {
        throw unauthorized;
      }
      if (cause instanceof RuntimeException runtime) {
        throw runtime;
      }
      throw new UnauthorizedException("JWKS refresh failed", cause != null ? cause : e);
    }
  }

  private static Optional<JwkEntry> findEntry(CachedKeys current, @Nullable String kid) {
    Map<String, JwkEntry> keyed = current.keyed();
    List<JwkEntry> unkeyed = current.unkeyed();
    if (kid != null && !kid.isBlank()) {
      return Optional.ofNullable(keyed.get(kid));
    }
    int total = keyed.size() + unkeyed.size();
    if (total != 1) {
      return Optional.empty();
    }
    return !unkeyed.isEmpty()
        ? Optional.of(unkeyed.getFirst())
        : Optional.of(keyed.values().iterator().next());
  }

  @SuppressWarnings("unchecked")
  private static CachedKeys parseKeys(
      Map<String, @Nullable Object> doc, Instant fetchedAt, Duration cacheTtl) {
    Object keysObj = doc.get("keys");
    if (!(keysObj instanceof List<?> rawList)) {
      return new CachedKeys(Map.of(), List.of(), fetchedAt.plus(cacheTtl), fetchedAt);
    }
    Map<String, JwkEntry> keyed = new LinkedHashMap<>();
    List<JwkEntry> unkeyed = new java.util.ArrayList<>();
    int count = 0;
    for (Object item : rawList) {
      if (count >= MAX_JWKS_KEYS) {
        break;
      }
      if (!(item instanceof Map<?, ?> rawMap)) {
        continue;
      }
      Map<String, @Nullable Object> jwk = (Map<String, @Nullable Object>) rawMap;
      Optional<PublicKey> key = toPublicKey(jwk);
      if (key.isPresent()) {
        String alg = jwk.get("alg") instanceof String s && !s.isBlank() ? s : null;
        JwkEntry entry = new JwkEntry(key.get(), alg);
        if (jwk.get("kid") instanceof String s && !s.isBlank()) {
          keyed.put(s, entry);
        } else {
          unkeyed.add(entry);
        }
        count++;
      }
    }
    return new CachedKeys(
        Map.copyOf(keyed), List.copyOf(unkeyed), fetchedAt.plus(cacheTtl), fetchedAt);
  }

  private static Optional<PublicKey> toPublicKey(Map<String, @Nullable Object> jwk) {
    Object use = jwk.get("use");
    if (use != null && !"sig".equals(use)) {
      return Optional.empty();
    }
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
    if (modulus.bitLength() < MIN_RSA_KEY_BITS) {
      return Optional.empty();
    }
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
    if (ownsHttpClient) {
      httpClient.close();
    }
  }

  record JwkEntry(PublicKey key, @Nullable String alg) {}

  private record CachedKeys(
      Map<String, JwkEntry> keyed, List<JwkEntry> unkeyed, Instant expiresAt, Instant fetchedAt) {

    static final CachedKeys EMPTY =
        new CachedKeys(Map.of(), List.of(), Instant.EPOCH, Instant.EPOCH);

    boolean isExpired(Instant now) {
      return !now.isBefore(expiresAt);
    }

    boolean canRefreshUnknownKid(Instant now, Duration cooldown) {
      return !now.isBefore(fetchedAt.plus(cooldown));
    }
  }
}
