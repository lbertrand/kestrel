package io.kestrel.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import io.kestrel.Response;

import org.junit.jupiter.api.Test;

class CacheControlAndEtagTest {

  @Test
  void cacheControlFormatsDirectivesAndValidatesCombinations() {
    assertThat(CacheControl.noStore().toHeaderValue()).isEqualTo("no-store");
    assertThat(CacheControl.noCache().toHeaderValue()).isEqualTo("no-cache");
    assertThat(CacheControl.publicMaxAge(Duration.ofMinutes(5)).toHeaderValue())
        .isEqualTo("public, max-age=300");
    assertThat(CacheControl.privateMaxAge(Duration.ofSeconds(30)).toHeaderValue())
        .isEqualTo("private, max-age=30");

    CacheControl rich =
        CacheControl.publicMaxAge(Duration.ofHours(1))
            .withMustRevalidate()
            .withStaleWhileRevalidate(Duration.ofSeconds(15))
            .withImmutable();
    assertThat(rich.toHeaderValue())
        .isEqualTo("public, max-age=3600, must-revalidate, stale-while-revalidate=15, immutable");
    assertThat(rich.toString()).isEqualTo(rich.toHeaderValue());
    assertThat(rich)
        .isEqualTo(
            CacheControl.builder()
                .isPublic()
                .maxAge(Duration.ofHours(1))
                .mustRevalidate()
                .staleWhileRevalidate(Duration.ofSeconds(15))
                .immutable()
                .build());
    assertThat(rich.hashCode()).isEqualTo(rich.toHeaderValue().hashCode());

    CacheControl smax =
        CacheControl.builder().isPublic().sharedMaxAge(Duration.ofMinutes(2)).build();
    assertThat(smax.toHeaderValue()).isEqualTo("public, s-maxage=120");
    assertThat(CacheControl.publicMaxAge(Duration.ZERO).toHeaderValue())
        .isEqualTo("public, max-age=0");

    assertThatThrownBy(() -> CacheControl.builder().build())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CacheControl.builder().isPublic().isPrivate().build())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CacheControl.builder().noStore().isPublic().build())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> CacheControl.builder().noStore().maxAge(Duration.ofSeconds(10)).build())
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> CacheControl.builder().maxAge(Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void etagHashesAndMatchesIfNoneMatchPerRfc9110() {
    Etag strong = Etag.strong("v1");
    assertThat(strong.value()).isEqualTo("\"v1\"");
    assertThat(strong.rawTag()).isEqualTo("v1");
    assertThat(strong.isWeak()).isFalse();

    Etag weak = Etag.weak("v1");
    assertThat(weak.value()).isEqualTo("W/\"v1\"");
    assertThat(weak.isWeak()).isTrue();
    assertThat(strong).isNotEqualTo(weak);

    Etag hashed = Etag.fromString("hello");
    assertThat(hashed).isEqualTo(Etag.fromString("hello"));
    assertThat(hashed.rawTag()).hasSize(32);
    assertThat(Etag.weakFromString("hello").isWeak()).isTrue();

    assertThat(strong.matchesIfNoneMatch(null)).isFalse();
    assertThat(strong.matchesIfNoneMatch("   ")).isFalse();
    assertThat(strong.matchesIfNoneMatch("*")).isTrue();
    assertThat(strong.matchesIfNoneMatch("\"v1\"")).isTrue();
    assertThat(strong.matchesIfNoneMatch("W/\"v1\"")).isTrue();
    assertThat(strong.matchesIfNoneMatch("\"other\", W/\"v1\", \"z\"")).isTrue();
    assertThat(strong.matchesIfNoneMatch("\"other\", \"z\"")).isFalse();
    assertThat(strong.matchesIfNoneMatch("unquoted")).isFalse();
    assertThat(strong.matchesIfNoneMatch("\"unclosed")).isFalse();

    assertThatThrownBy(() -> Etag.strong(" ")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Etag.strong("bad\"tag")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Etag.strong("bad\ntag")).isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void responseHelpersAttachEtagCacheControlAnd304() {
    Etag etag = Etag.strong("abc");
    CacheControl cc = CacheControl.publicMaxAge(Duration.ofMinutes(1));
    Response<Void> r304 = Response.notModified(etag, cc);
    assertThat(r304.status()).isEqualTo(304);
    assertThat(r304.headers()).containsEntry("ETag", "\"abc\"");
    assertThat(r304.headers()).containsEntry("Cache-Control", "public, max-age=60");
    assertThat(r304.body()).isNull();

    Response<String> r200 = Response.status(200).etag(etag).cacheControl(cc).body("ok");
    assertThat(r200.headers()).containsEntry("ETag", "\"abc\"");
    assertThat(r200.headers()).containsEntry("Cache-Control", "public, max-age=60");
  }
}
