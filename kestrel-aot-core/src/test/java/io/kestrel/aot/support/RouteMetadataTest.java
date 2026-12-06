package io.kestrel.aot.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RouteMetadataTest {

  @Test
  void normalizesAndJoinsPathsAndExtractsParams() {
    assertThat(RouteMetadata.normalizeBase("")).isEmpty();
    assertThat(RouteMetadata.normalizeBase("/")).isEmpty();
    assertThat(RouteMetadata.normalizeBase("catalog/")).isEqualTo("/catalog");

    assertThat(RouteMetadata.joinPaths("", "")).isEqualTo("/");
    assertThat(RouteMetadata.joinPaths("/catalog/", "/")).isEqualTo("/catalog");
    assertThat(RouteMetadata.joinPaths("catalog", "items/{id}/")).isEqualTo("/catalog/items/{id}");
    assertThat(RouteMetadata.joinPaths("/api/", "//v1/{a}/{b}")).isEqualTo("/api/v1/{a}/{b}");

    assertThat(RouteMetadata.extractPathParams("/api/v1/{a}/{b}")).containsExactly("a", "b");
  }
}
