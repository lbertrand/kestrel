package io.kestrel.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class RoutePathMatcherTest {

  @Test
  void normalizePrefixStripsWildcardsAndTrailingSlashes() {
    assertThat(RoutePathMatcher.normalizePrefix("/api/*")).isEqualTo("/api");
    assertThat(RoutePathMatcher.normalizePrefix("/api/")).isEqualTo("/api");
    assertThat(RoutePathMatcher.normalizePrefix("admin/")).isEqualTo("/admin");
    assertThat(RoutePathMatcher.normalizePrefix("/*")).isEqualTo("/");
    assertThat(RoutePathMatcher.normalizePrefix("/")).isEqualTo("/");

    assertThatThrownBy(() -> RoutePathMatcher.normalizePrefix("   "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("blank");
  }

  @Test
  void matchesPrefixHandlesTrailingSlashesAndSegmentBoundaries() {
    assertThat(RoutePathMatcher.matchesPrefix("/api/", "/api")).isTrue();
    assertThat(RoutePathMatcher.matchesPrefix("/api/", "/api/items")).isTrue();
    assertThat(RoutePathMatcher.matchesPrefix("/api/*", "/api/items")).isTrue();
    assertThat(RoutePathMatcher.matchesPrefix("/api/", "/apiv2")).isFalse();
    assertThat(RoutePathMatcher.matchesPrefix("/", "/anything")).isTrue();
    assertThat(RoutePathMatcher.matchesPrefix("/*", "/anything")).isTrue();
  }

  @Test
  void matchesSegmentsZeroAllocationHandlesParamsAndTrailingSlashes() {
    List<String> root = RoutePathMatcher.splitSegments("/");
    assertThat(root).isEmpty();
    assertThat(RoutePathMatcher.matchesSegments(root, "/")).isTrue();
    assertThat(RoutePathMatcher.matchesSegments(root, "")).isTrue();
    assertThat(RoutePathMatcher.matchesSegments(root, "/a")).isFalse();

    List<String> pattern = RoutePathMatcher.splitSegments("/users/{id}/orders");
    assertThat(RoutePathMatcher.matchesSegments(pattern, "/users/42/orders")).isTrue();
    assertThat(RoutePathMatcher.matchesSegments(pattern, "/users/42/orders/")).isTrue();
    assertThat(RoutePathMatcher.matchesSegments(pattern, "/users/42")).isFalse();
    assertThat(RoutePathMatcher.matchesSegments(pattern, "/users/42/orders/extra")).isFalse();
    assertThat(RoutePathMatcher.matchesSegments(pattern, "/other/42/orders")).isFalse();
  }
}
