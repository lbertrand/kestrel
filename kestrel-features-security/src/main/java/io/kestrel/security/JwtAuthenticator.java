package io.kestrel.security;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import javax.crypto.spec.SecretKeySpec;

import io.kestrel.Config;
import io.kestrel.KestrelRequest;
import io.kestrel.LifecycleComponent;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.httpclient.KestrelHttpClient;

import org.jspecify.annotations.Nullable;

/**
 * Zero-reflection JWT bearer {@link Authenticator} using JDK cryptography and {@link
 * KestrelHttpClient} for remote JWKS key discovery.
 */
public final class JwtAuthenticator implements Authenticator, LifecycleComponent, AutoCloseable {

  private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();
  private static final String BEARER_WORD = "Bearer";
  private static final int MAX_TOKEN_LENGTH = 32_768;
  private static final long MIN_EPOCH_SECOND = -10_000_000_000L;
  private static final long MAX_EPOCH_SECOND = 253_402_300_799L;

  private final @Nullable Key staticKey;
  private final @Nullable JwksKeySource jwksSource;
  private final @Nullable String issuer;
  private final @Nullable String audience;
  private final Duration clockSkew;
  private final Clock clock;
  private final boolean requireExpiration;
  private final String[] rolesClaimSegments;
  private final String[] permissionsClaimSegments;
  private final RolePermissionResolver rolePermissionResolver;

  private JwtAuthenticator(Builder builder) {
    this.staticKey = builder.staticKey;
    this.jwksSource =
        builder.jwksUri != null
            ? new JwksKeySource(
                builder.jwksUri,
                builder.httpClient != null
                    ? builder.httpClient
                    : KestrelHttpClient.create(
                        KestrelHttpClient.builder()
                            .maxResponseBodyBytes(1_048_576)
                            .followRedirects(false)
                            .build()),
                builder.httpClient == null,
                builder.jwksCacheTtl,
                builder.jwksRefreshCooldown,
                builder.clock)
            : null;
    this.issuer = builder.issuer;
    this.audience = builder.audience;
    this.clockSkew = builder.clockSkew;
    this.clock = builder.clock;
    this.requireExpiration = builder.requireExpiration;
    this.rolesClaimSegments = splitDottedPath(builder.rolesClaim);
    this.permissionsClaimSegments = splitDottedPath(builder.permissionsClaim);
    this.rolePermissionResolver = builder.rolePermissionResolver;
  }

  /** Creates a new {@link Builder} for configuring a {@link JwtAuthenticator}. */
  public static Builder builder() {
    return new Builder();
  }

  /**
   * Builds a {@link JwtAuthenticator} from {@link Config} under {@code prefix} (for example {@code
   * "security.jwt"}).
   */
  public static JwtAuthenticator fromConfig(Config config, String prefix) {
    Objects.requireNonNull(config, "config must not be null");
    Objects.requireNonNull(prefix, "prefix must not be null");
    Config scoped = config.prefixed(prefix);
    Builder builder = builder();
    scoped.getString("secret").filter(s -> !s.isBlank()).ifPresent(builder::hmacSecret);
    scoped.getString("jwks-uri").filter(s -> !s.isBlank()).ifPresent(builder::jwksUri);
    scoped.getString("issuer").filter(s -> !s.isBlank()).ifPresent(builder::issuer);
    scoped.getString("audience").filter(s -> !s.isBlank()).ifPresent(builder::audience);
    scoped.getString("roles-claim").filter(s -> !s.isBlank()).ifPresent(builder::rolesClaim);
    scoped
        .getString("permissions-claim")
        .filter(s -> !s.isBlank())
        .ifPresent(builder::permissionsClaim);
    scoped.getDuration("clock-skew").ifPresent(builder::clockSkew);
    scoped.getDuration("jwks-cache-ttl").ifPresent(builder::jwksCacheTtl);
    return builder.build();
  }

  @Override
  public Optional<Principal> authenticate(KestrelRequest request) {
    Objects.requireNonNull(request, "request must not be null");
    Optional<String> header = request.header(HttpHeaderNames.AUTHORIZATION);
    if (header.isEmpty()) {
      return Optional.empty();
    }
    String rawHeader = header.get().trim();
    if (BEARER_WORD.equalsIgnoreCase(rawHeader)) {
      throw new UnauthorizedException("Empty Bearer token");
    }
    if (rawHeader.length() <= BEARER_WORD.length()
        || !rawHeader.regionMatches(true, 0, BEARER_WORD, 0, BEARER_WORD.length())) {
      return Optional.empty();
    }
    char sep = rawHeader.charAt(BEARER_WORD.length());
    if (sep != ' ' && sep != '\t') {
      return Optional.empty();
    }
    String token = rawHeader.substring(BEARER_WORD.length() + 1).trim();
    if (token.isEmpty()) {
      throw new UnauthorizedException("Empty Bearer token");
    }
    return Optional.of(verifyAndExtract(token));
  }

  private Principal verifyAndExtract(String token) {
    String[] parts = splitJwt(token);
    Map<String, @Nullable Object> header = decodeJsonSegment(parts[0], "header");
    if (header.containsKey("crit")) {
      throw new UnauthorizedException("Unsupported critical JWT header");
    }
    String alg = header.get("alg") instanceof String s ? s : "";
    String kid = header.get("kid") instanceof String s ? s : null;
    Key key = resolveKey(kid, alg);

    byte[] signingInput = JwtSignatureVerifier.utf8(parts[0] + "." + parts[1]);
    byte[] signature = decodeBase64Url(parts[2], "signature");
    if (!JwtSignatureVerifier.verify(alg, signingInput, signature, key)) {
      throw new UnauthorizedException("Invalid JWT signature");
    }

    Map<String, @Nullable Object> claims = decodeJsonSegment(parts[1], "payload");
    validateTimeClaims(claims);
    validateIssuerAndAudience(claims);
    return toPrincipal(claims);
  }

  private Key resolveKey(@Nullable String kid, String tokenAlg) {
    if (jwksSource != null) {
      JwksKeySource.JwkEntry entry =
          jwksSource
              .resolveEntry(kid)
              .orElseThrow(() -> new UnauthorizedException("No matching JWK found"));
      if (entry.alg() != null && !entry.alg().equals(tokenAlg)) {
        throw new UnauthorizedException("JWT alg does not match JWK alg");
      }
      return entry.key();
    }
    return Objects.requireNonNull(staticKey);
  }

  private void validateTimeClaims(Map<String, @Nullable Object> claims) {
    Instant now = clock.instant();
    if (claims.containsKey("exp")) {
      long expEpoch = parseEpochSecond(claims.get("exp"), "exp");
      if (!now.minus(clockSkew).isBefore(Instant.ofEpochSecond(expEpoch))) {
        throw new UnauthorizedException("JWT token expired");
      }
    } else if (requireExpiration) {
      throw new UnauthorizedException("Missing required JWT exp claim");
    }
    if (claims.containsKey("nbf")) {
      long nbfEpoch = parseEpochSecond(claims.get("nbf"), "nbf");
      if (now.plus(clockSkew).isBefore(Instant.ofEpochSecond(nbfEpoch))) {
        throw new UnauthorizedException("JWT token not yet valid");
      }
    }
  }

  private static long parseEpochSecond(@Nullable Object value, String claimName) {
    if (!(value instanceof Number num)) {
      throw new UnauthorizedException("Invalid JWT " + claimName + " claim");
    }
    double d = num.doubleValue();
    if (!Double.isFinite(d) || d < MIN_EPOCH_SECOND || d > MAX_EPOCH_SECOND) {
      throw new UnauthorizedException("Invalid JWT " + claimName + " claim");
    }
    return num.longValue();
  }

  private void validateIssuerAndAudience(Map<String, @Nullable Object> claims) {
    if (issuer != null && !issuer.equals(claims.get("iss"))) {
      throw new UnauthorizedException("Invalid JWT issuer");
    }
    if (audience != null && !matchesAudience(claims.get("aud"), audience)) {
      throw new UnauthorizedException("Invalid JWT audience");
    }
  }

  private static boolean matchesAudience(@Nullable Object audClaim, String expected) {
    if (audClaim instanceof String single) {
      return expected.equals(single);
    }
    if (audClaim instanceof List<?> list) {
      return list.stream().anyMatch(item -> expected.equals(item));
    }
    return false;
  }

  private Principal toPrincipal(Map<String, @Nullable Object> claims) {
    String subject = claims.get("sub") instanceof String s ? s.trim() : "";
    if (subject.isEmpty()) {
      throw new UnauthorizedException("JWT missing subject claim");
    }
    Set<String> roles = extractStringSet(resolveClaimPath(claims, rolesClaimSegments), false);
    Set<String> permissions = new LinkedHashSet<>();
    permissions.addAll(extractStringSet(resolveClaimPath(claims, permissionsClaimSegments), true));
    permissions.addAll(extractStringSet(claims.get("scope"), true));
    permissions.addAll(extractStringSet(claims.get("scp"), true));
    permissions.addAll(rolePermissionResolver.permissionsForRoles(roles));

    Map<String, String> stringClaims = new LinkedHashMap<>();
    for (var entry : claims.entrySet()) {
      if (entry.getValue() != null) {
        stringClaims.put(entry.getKey(), String.valueOf(entry.getValue()));
      }
    }
    return new Principal(subject, roles, permissions, stringClaims);
  }

  private static String[] splitDottedPath(String path) {
    return path.indexOf('.') < 0 ? new String[] {path} : path.split("\\.");
  }

  private static @Nullable Object resolveClaimPath(
      Map<String, @Nullable Object> claims, String[] segments) {
    if (segments.length == 1) {
      return claims.get(segments[0]);
    }
    Object current = claims;
    for (String segment : segments) {
      if (!(current instanceof Map<?, ?> map)) {
        return null;
      }
      current = map.get(segment);
    }
    return current;
  }

  private static Set<String> extractStringSet(@Nullable Object raw, boolean splitSpaces) {
    if (raw instanceof String s) {
      return splitStringValues(s, splitSpaces);
    }
    if (raw instanceof List<?> list) {
      Set<String> values = new LinkedHashSet<>();
      for (Object item : list) {
        if (item instanceof String s && !s.isBlank()) {
          values.add(s.trim());
        }
      }
      return values;
    }
    return Set.of();
  }

  private static Set<String> splitStringValues(String raw, boolean splitSpaces) {
    if (raw.isBlank()) {
      return Set.of();
    }
    if (!splitSpaces) {
      return Set.of(raw.trim());
    }
    Set<String> values = new LinkedHashSet<>();
    int len = raw.length();
    int i = 0;
    while (i < len) {
      while (i < len && Character.isWhitespace(raw.charAt(i))) {
        i++;
      }
      int start = i;
      while (i < len && !Character.isWhitespace(raw.charAt(i))) {
        i++;
      }
      if (start < i) {
        values.add(raw.substring(start, i));
      }
    }
    return values;
  }

  private static String[] splitJwt(String token) {
    if (token.length() > MAX_TOKEN_LENGTH) {
      throw new UnauthorizedException("JWT token exceeds maximum allowed length");
    }
    int firstDot = token.indexOf('.');
    if (firstDot <= 0) {
      throw new UnauthorizedException("Malformed JWT token");
    }
    int secondDot = token.indexOf('.', firstDot + 1);
    if (secondDot <= firstDot + 1 || secondDot >= token.length() - 1) {
      throw new UnauthorizedException("Malformed JWT token");
    }
    if (token.indexOf('.', secondDot + 1) >= 0) {
      throw new UnauthorizedException("Malformed JWT token");
    }
    return new String[] {
      token.substring(0, firstDot),
      token.substring(firstDot + 1, secondDot),
      token.substring(secondDot + 1)
    };
  }

  private static Map<String, @Nullable Object> decodeJsonSegment(String segment, String label) {
    byte[] decoded = decodeBase64Url(segment, label);
    try {
      return JwtJsonParser.parseObject(new String(decoded, StandardCharsets.UTF_8));
    } catch (IllegalArgumentException e) {
      throw new UnauthorizedException("Invalid JWT " + label, e);
    }
  }

  private static byte[] decodeBase64Url(String value, String label) {
    try {
      return URL_DECODER.decode(value);
    } catch (IllegalArgumentException e) {
      throw new UnauthorizedException("Invalid base64url in JWT " + label, e);
    }
  }

  @Override
  public void start() {}

  @Override
  public void stop(Duration timeout) {
    close();
  }

  @Override
  public void close() {
    if (jwksSource != null) {
      jwksSource.close();
    }
  }

  /** Fluent builder for {@link JwtAuthenticator}. */
  public static final class Builder {

    private @Nullable Key staticKey;
    private @Nullable String jwksUri;
    private @Nullable KestrelHttpClient httpClient;
    private @Nullable String issuer;
    private @Nullable String audience;
    private Duration clockSkew = Duration.ofSeconds(30);
    private Duration jwksCacheTtl = Duration.ofMinutes(5);
    private Duration jwksRefreshCooldown = Duration.ofSeconds(30);
    private Clock clock = Clock.systemUTC();
    private String rolesClaim = "roles";
    private String permissionsClaim = "permissions";
    private RolePermissionResolver rolePermissionResolver = roles -> Set.of();
    private boolean requireExpiration;

    private Builder() {}

    /** Configures an HMAC-SHA256 shared secret (at least 32 bytes recommended). */
    public Builder hmacSecret(String secret) {
      Objects.requireNonNull(secret, "secret must not be null");
      if (secret.isBlank()) {
        throw new IllegalArgumentException("secret must not be blank");
      }
      return hmacSecret(secret.getBytes(StandardCharsets.UTF_8));
    }

    /** Configures raw HMAC-SHA256 secret bytes. */
    public Builder hmacSecret(byte[] secretBytes) {
      Objects.requireNonNull(secretBytes, "secretBytes must not be null");
      if (secretBytes.length == 0) {
        throw new IllegalArgumentException("secretBytes must not be empty");
      }
      this.staticKey = new SecretKeySpec(secretBytes.clone(), "HmacSHA256");
      this.jwksUri = null;
      return this;
    }

    /** Configures a static asymmetric {@link PublicKey} (RSA, EC P-256, or Ed25519). */
    public Builder publicKey(PublicKey publicKey) {
      this.staticKey = Objects.requireNonNull(publicKey, "publicKey must not be null");
      this.jwksUri = null;
      return this;
    }

    /** Configures a remote JWKS endpoint URI fetched via {@link KestrelHttpClient}. */
    public Builder jwksUri(String jwksUri) {
      Objects.requireNonNull(jwksUri, "jwksUri must not be null");
      if (jwksUri.isBlank()) {
        throw new IllegalArgumentException("jwksUri must not be blank");
      }
      this.jwksUri = jwksUri.trim();
      this.staticKey = null;
      return this;
    }

    /** Supplies a custom {@link KestrelHttpClient} instance for JWKS requests. */
    public Builder httpClient(KestrelHttpClient httpClient) {
      this.httpClient = Objects.requireNonNull(httpClient, "httpClient must not be null");
      return this;
    }

    /** Requires matching {@code iss} claim. */
    public Builder issuer(String issuer) {
      this.issuer = Objects.requireNonNull(issuer, "issuer must not be null");
      return this;
    }

    /** Requires matching {@code aud} claim. */
    public Builder audience(String audience) {
      this.audience = Objects.requireNonNull(audience, "audience must not be null");
      return this;
    }

    /** Sets allowed clock skew for {@code exp} and {@code nbf} validation (default 30s). */
    public Builder clockSkew(Duration clockSkew) {
      Objects.requireNonNull(clockSkew, "clockSkew must not be null");
      if (clockSkew.isNegative()) {
        throw new IllegalArgumentException("clockSkew must be non-negative");
      }
      this.clockSkew = clockSkew;
      return this;
    }

    /** Sets JWKS cache TTL (default 5 minutes). */
    public Builder jwksCacheTtl(Duration jwksCacheTtl) {
      Objects.requireNonNull(jwksCacheTtl, "jwksCacheTtl must not be null");
      if (jwksCacheTtl.isZero() || jwksCacheTtl.isNegative()) {
        throw new IllegalArgumentException("jwksCacheTtl must be positive");
      }
      this.jwksCacheTtl = jwksCacheTtl;
      return this;
    }

    /** Sets minimum interval between unknown-{@code kid} JWKS refreshes (default 30s). */
    public Builder jwksRefreshCooldown(Duration jwksRefreshCooldown) {
      Objects.requireNonNull(jwksRefreshCooldown, "jwksRefreshCooldown must not be null");
      if (jwksRefreshCooldown.isNegative()) {
        throw new IllegalArgumentException("jwksRefreshCooldown must be non-negative");
      }
      this.jwksRefreshCooldown = jwksRefreshCooldown;
      return this;
    }

    /** Sets the {@link Clock} used for {@code exp}/{@code nbf} validation. */
    public Builder clock(Clock clock) {
      this.clock = Objects.requireNonNull(clock, "clock must not be null");
      return this;
    }

    /** Sets the claim name or dotted path for roles (default {@code "roles"}). */
    public Builder rolesClaim(String rolesClaim) {
      Objects.requireNonNull(rolesClaim, "rolesClaim must not be null");
      this.rolesClaim = rolesClaim;
      return this;
    }

    /** Sets the claim name or dotted path for permissions (default {@code "permissions"}). */
    public Builder permissionsClaim(String permissionsClaim) {
      Objects.requireNonNull(permissionsClaim, "permissionsClaim must not be null");
      this.permissionsClaim = permissionsClaim;
      return this;
    }

    /** Configures an optional {@link RolePermissionResolver} expanding roles into permissions. */
    public Builder rolePermissionResolver(RolePermissionResolver resolver) {
      this.rolePermissionResolver = Objects.requireNonNull(resolver, "resolver must not be null");
      return this;
    }

    /** Configures whether tokens must include an {@code exp} claim (default {@code false}). */
    public Builder requireExpiration(boolean requireExpiration) {
      this.requireExpiration = requireExpiration;
      return this;
    }

    /** Builds the configured {@link JwtAuthenticator}. */
    public JwtAuthenticator build() {
      if (staticKey == null && jwksUri == null) {
        throw new IllegalStateException("Configure hmacSecret, publicKey, or jwksUri");
      }
      return new JwtAuthenticator(this);
    }
  }
}
