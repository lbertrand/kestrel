package io.kestrel.cors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;

import io.kestrel.HttpMethod;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class CorsTest {

  @Test
  void permissiveCreatesWildcardConfiguration() {
    Cors cors = Cors.permissive();

    assertThat(cors.allowedOrigins()).containsExactly("*");
    assertThat(cors.allowedMethods())
        .containsExactly("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS");
    assertThat(cors.allowedHeaders()).containsExactly("*");
    assertThat(cors.exposedHeaders()).isEmpty();
    assertThat(cors.credentialsAllowed()).isFalse();
    assertThat(cors.maxAge()).isEmpty();
  }

  @Test
  void fluentBuildersReturnImmutableCopies() {
    Cors base = Cors.allowOrigins(" https://app.example.com ");
    Cors configured =
        base.allowMethods(HttpMethod.GET, HttpMethod.POST)
            .allowHeaders(" Content-Type ", "Authorization")
            .exposeHeaders(" X-Job-ID ")
            .allowCredentials(true)
            .maxAge(Duration.ofHours(1));

    assertThat(base.allowedOrigins()).containsExactly("https://app.example.com");
    assertThat(base.credentialsAllowed()).isFalse();
    assertThat(base.maxAge()).isEmpty();

    assertThat(configured.allowedOrigins()).containsExactly("https://app.example.com");
    assertThat(configured.allowedMethods()).containsExactly("GET", "POST");
    assertThat(configured.allowedHeaders()).containsExactly("Content-Type", "Authorization");
    assertThat(configured.exposedHeaders()).containsExactly("X-Job-ID");
    assertThat(configured.credentialsAllowed()).isTrue();
    assertThat(configured.maxAge()).contains(Duration.ofHours(1));

    Cors cleared = configured.allowMethods("get", "patch").exposeHeaders().maxAge(Duration.ZERO);
    assertThat(cleared.allowedMethods()).containsExactly("GET", "PATCH");
    assertThat(cleared.exposedHeaders()).isEmpty();
    assertThat(cleared.maxAge()).contains(Duration.ZERO);
  }

  @Test
  void rejectsInvalidConfiguration() {
    assertThatThrownBy(() -> Cors.allowOrigins((String[]) null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> Cors.allowOrigins(List.of()))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("origins must not be empty");
    assertThatThrownBy(() -> Cors.allowOrigins("  "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("origins must not contain blank entries");

    assertThatThrownBy(() -> Cors.permissive().allowMethods(new HttpMethod[0]))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("methods must not be empty");
    assertThatThrownBy(() -> Cors.permissive().allowMethods(" "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("methods must not contain blank entries");

    assertThatThrownBy(() -> Cors.permissive().allowHeaders())
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("headers must not be empty");
    assertThatThrownBy(() -> Cors.permissive().allowHeaders(" "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("headers must not contain blank entries");

    assertThatThrownBy(() -> Cors.permissive().exposeHeaders(" "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("exposedHeaders must not contain blank entries");

    assertThatThrownBy(() -> Cors.permissive().allowCredentials(true))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("wildcard '*'");

    assertThatThrownBy(() -> Cors.permissive().maxAge(Duration.ofSeconds(-1)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("maxAge must not be negative");
  }
}
