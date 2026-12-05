package io.kestrel.http;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Immutable HTTP {@code Cache-Control} header value builder and formatter.
 *
 * <p>Provides safe factory methods and a fluent builder enforcing standard directive combinations.
 */
public final class CacheControl {

  private static final CacheControl NO_STORE = builder().noStore().build();
  private static final CacheControl NO_CACHE = builder().noCache().build();

  private final boolean isPublic;
  private final boolean isPrivate;
  private final boolean noStore;
  private final boolean noCache;
  private final boolean mustRevalidate;
  private final boolean immutable;
  private final @Nullable Duration maxAge;
  private final @Nullable Duration sharedMaxAge;
  private final @Nullable Duration staleWhileRevalidate;
  private final String headerValue;

  private CacheControl(Builder builder) {
    this.isPublic = builder.isPublic;
    this.isPrivate = builder.isPrivate;
    this.noStore = builder.noStore;
    this.noCache = builder.noCache;
    this.mustRevalidate = builder.mustRevalidate;
    this.immutable = builder.immutable;
    this.maxAge = builder.maxAge;
    this.sharedMaxAge = builder.sharedMaxAge;
    this.staleWhileRevalidate = builder.staleWhileRevalidate;
    this.headerValue = formatHeader();
  }

  /** Returns {@code Cache-Control: no-store}. */
  public static CacheControl noStore() {
    return NO_STORE;
  }

  /** Returns {@code Cache-Control: no-cache}. */
  public static CacheControl noCache() {
    return NO_CACHE;
  }

  /** Returns {@code Cache-Control: public, max-age=<seconds>}. */
  public static CacheControl publicMaxAge(Duration maxAge) {
    return builder().isPublic().maxAge(maxAge).build();
  }

  /** Returns {@code Cache-Control: private, max-age=<seconds>}. */
  public static CacheControl privateMaxAge(Duration maxAge) {
    return builder().isPrivate().maxAge(maxAge).build();
  }

  /** Returns a new {@link CacheControl} builder. */
  public static Builder builder() {
    return new Builder();
  }

  /** Returns a copy with {@code must-revalidate} enabled. */
  public CacheControl withMustRevalidate() {
    return toBuilder().mustRevalidate().build();
  }

  /** Returns a copy with {@code stale-while-revalidate=<seconds>} set. */
  public CacheControl withStaleWhileRevalidate(Duration duration) {
    return toBuilder().staleWhileRevalidate(duration).build();
  }

  /** Returns a copy with {@code immutable} enabled. */
  public CacheControl withImmutable() {
    return toBuilder().immutable().build();
  }

  /** Returns the formatted {@code Cache-Control} header value. */
  public String toHeaderValue() {
    return headerValue;
  }

  @Override
  public String toString() {
    return headerValue;
  }

  @Override
  public boolean equals(@Nullable Object obj) {
    return this == obj
        || (obj instanceof CacheControl other && headerValue.equals(other.headerValue));
  }

  @Override
  public int hashCode() {
    return headerValue.hashCode();
  }

  private Builder toBuilder() {
    Builder b = new Builder();
    b.isPublic = isPublic;
    b.isPrivate = isPrivate;
    b.noStore = noStore;
    b.noCache = noCache;
    b.mustRevalidate = mustRevalidate;
    b.immutable = immutable;
    b.maxAge = maxAge;
    b.sharedMaxAge = sharedMaxAge;
    b.staleWhileRevalidate = staleWhileRevalidate;
    return b;
  }

  private String formatHeader() {
    List<String> parts = new ArrayList<>();
    if (noStore) {
      parts.add("no-store");
    }
    if (noCache) {
      parts.add("no-cache");
    }
    if (isPublic) {
      parts.add("public");
    }
    if (isPrivate) {
      parts.add("private");
    }
    if (maxAge != null) {
      parts.add("max-age=" + maxAge.toSeconds());
    }
    if (sharedMaxAge != null) {
      parts.add("s-maxage=" + sharedMaxAge.toSeconds());
    }
    if (mustRevalidate) {
      parts.add("must-revalidate");
    }
    if (staleWhileRevalidate != null) {
      parts.add("stale-while-revalidate=" + staleWhileRevalidate.toSeconds());
    }
    if (immutable) {
      parts.add("immutable");
    }
    return String.join(", ", parts);
  }

  /** Fluent builder for {@link CacheControl}. */
  public static final class Builder {

    private boolean isPublic;
    private boolean isPrivate;
    private boolean noStore;
    private boolean noCache;
    private boolean mustRevalidate;
    private boolean immutable;
    private @Nullable Duration maxAge;
    private @Nullable Duration sharedMaxAge;
    private @Nullable Duration staleWhileRevalidate;

    private Builder() {}

    /** Adds the {@code public} directive. */
    public Builder isPublic() {
      this.isPublic = true;
      return this;
    }

    /** Adds the {@code private} directive. */
    public Builder isPrivate() {
      this.isPrivate = true;
      return this;
    }

    /** Adds the {@code no-store} directive. */
    public Builder noStore() {
      this.noStore = true;
      return this;
    }

    /** Adds the {@code no-cache} directive. */
    public Builder noCache() {
      this.noCache = true;
      return this;
    }

    /** Adds the {@code must-revalidate} directive. */
    public Builder mustRevalidate() {
      this.mustRevalidate = true;
      return this;
    }

    /** Adds the {@code immutable} directive. */
    public Builder immutable() {
      this.immutable = true;
      return this;
    }

    /** Sets {@code max-age} in seconds (must be non-negative). */
    public Builder maxAge(Duration maxAge) {
      this.maxAge = requireNonNegative(maxAge, "maxAge");
      return this;
    }

    /** Sets {@code s-maxage} in seconds (must be non-negative). */
    public Builder sharedMaxAge(Duration sharedMaxAge) {
      this.sharedMaxAge = requireNonNegative(sharedMaxAge, "sMaxAge");
      return this;
    }

    /** Sets {@code stale-while-revalidate} in seconds (must be non-negative). */
    public Builder staleWhileRevalidate(Duration duration) {
      this.staleWhileRevalidate = requireNonNegative(duration, "staleWhileRevalidate");
      return this;
    }

    /** Builds the immutable {@link CacheControl}. */
    public CacheControl build() {
      if (isPublic && isPrivate) {
        throw new IllegalArgumentException("CacheControl cannot be both public and private");
      }
      if (noStore && (isPublic || isPrivate || maxAge != null || sharedMaxAge != null)) {
        throw new IllegalArgumentException(
            "CacheControl no-store cannot be combined with public, private, max-age, or s-maxage");
      }
      if (!hasAnyDirective()) {
        throw new IllegalArgumentException("CacheControl must specify at least one directive");
      }
      return new CacheControl(this);
    }

    private boolean hasAnyDirective() {
      return isPublic
          || isPrivate
          || noStore
          || noCache
          || mustRevalidate
          || immutable
          || maxAge != null
          || sharedMaxAge != null
          || staleWhileRevalidate != null;
    }

    private static Duration requireNonNegative(Duration duration, String name) {
      Objects.requireNonNull(duration, name + " must not be null");
      if (duration.isNegative()) {
        throw new IllegalArgumentException(name + " must not be negative");
      }
      return duration;
    }
  }
}
