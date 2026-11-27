package io.kestrel.staticfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class StaticFilesTest {

  @Test
  void testFromClasspath() {
    var staticFiles = StaticFiles.fromClasspath("/static");
    assertThat(staticFiles.mappings().get(0).location()).isEqualTo("/static");
    assertThat(staticFiles.mappings().get(0).context()).isEqualTo("/");
  }

  @Test
  void testFluentApi() {
    var staticFiles = StaticFiles.fromClasspath("/static").at("/web").and("/other").at("/another");

    assertThat(staticFiles.mappings()).hasSize(2);
    assertThat(staticFiles.mappings().get(0).location()).isEqualTo("/static");
    assertThat(staticFiles.mappings().get(0).context()).isEqualTo("/web");
    assertThat(staticFiles.mappings().get(1).location()).isEqualTo("/other");
    assertThat(staticFiles.mappings().get(1).context()).isEqualTo("/another");
  }

  @Test
  void testAtWithEmptyMappings() {
    var staticFiles = new StaticFiles(List.of());
    assertThat(staticFiles.at("/path")).isSameAs(staticFiles);
  }

  @Test
  void testHelidonFeature() {
    var staticFiles = StaticFiles.fromClasspath("/static").and("/extra").at("/ui");
    var feature = staticFiles.helidonFeature();
    assertThat(feature).isNotNull();
  }

  @Test
  void defensivelyCopiesMappingsAndRejectsNulls() {
    var mutable = new ArrayList<>(List.of(new StaticFiles.StaticMapping("/static", "/")));
    var staticFiles = new StaticFiles(mutable);
    mutable.add(new StaticFiles.StaticMapping("/other", "/other"));
    assertThat(staticFiles.mappings()).hasSize(1);
    assertThatThrownBy(() -> staticFiles.mappings().clear())
        .isInstanceOf(UnsupportedOperationException.class);
    assertThatThrownBy(() -> new StaticFiles(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new StaticFiles.StaticMapping(null, "/"))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new StaticFiles.StaticMapping("/static", null))
        .isInstanceOf(NullPointerException.class);
  }
}
