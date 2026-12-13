package io.kestrel.aot.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RouteMetadataTest {

  @Test
  void normalizesAndJoinsPathsAndExtractsParams() {
    assertThat(RouteMetadata.normalizeBase("")).isEmpty();
    assertThat(RouteMetadata.normalizeBase("/")).isEmpty();
    assertThat(RouteMetadata.normalizeBase("a/")).isEqualTo("/a");
    assertThat(RouteMetadata.normalizeBase("catalog/")).isEqualTo("/catalog");

    assertThat(RouteMetadata.joinPaths("", "")).isEqualTo("/");
    assertThat(RouteMetadata.joinPaths("/catalog/", "/")).isEqualTo("/catalog");
    assertThat(RouteMetadata.joinPaths("a", "/b/")).isEqualTo("/a/b");
    assertThat(RouteMetadata.joinPaths("catalog", "items/{id}/")).isEqualTo("/catalog/items/{id}");
    assertThat(RouteMetadata.joinPaths("/api/", "//v1/{a}/{b}")).isEqualTo("/api/v1/{a}/{b}");

    assertThat(RouteMetadata.extractPathParams("/api/v1/{a}/{b}")).containsExactly("a", "b");

    javax.lang.model.element.TypeElement withoutPath =
        (javax.lang.model.element.TypeElement)
            java.lang.reflect.Proxy.newProxyInstance(
                javax.lang.model.element.TypeElement.class.getClassLoader(),
                new Class<?>[] {javax.lang.model.element.TypeElement.class},
                (p, m, a) -> null);
    assertThat(RouteMetadata.normalizeFullPath(withoutPath, "items")).isEqualTo("/items");

    assertThat(new io.kestrel.aot.core.RouteAnnotationExtension().order()).isEqualTo(1000);
    assertThat(new io.kestrel.aot.core.HttpCachingAotExtension().order()).isEqualTo(-500);
    assertThat(new io.kestrel.aot.core.HttpCachingAotExtension().getSupportedAnnotationTypes())
        .isNotEmpty();
    assertThat(new io.kestrel.aot.core.AppHygieneAotExtension().getSupportedOptions())
        .contains("kestrel.guardrails");
    assertThat(new io.kestrel.aot.core.AppHygieneAotExtension().getSupportedAnnotationTypes())
        .isNotEmpty();
    assertThat(new io.kestrel.aot.core.ConfigPrefixAotExtension().getSupportedAnnotationTypes())
        .isNotEmpty();

    for (Class<? extends java.lang.annotation.Annotation> ann :
        java.util.List.of(
            io.kestrel.aot.annotations.Get.class,
            io.kestrel.aot.annotations.Post.class,
            io.kestrel.aot.annotations.Put.class,
            io.kestrel.aot.annotations.Delete.class,
            io.kestrel.aot.annotations.Patch.class)) {
      javax.lang.model.element.ExecutableElement exec =
          (javax.lang.model.element.ExecutableElement)
              java.lang.reflect.Proxy.newProxyInstance(
                  javax.lang.model.element.ExecutableElement.class.getClassLoader(),
                  new Class<?>[] {javax.lang.model.element.ExecutableElement.class},
                  (p, m, a) -> {
                    if ("getAnnotation".equals(m.getName()) && a != null && a[0] == ann) {
                      return java.lang.reflect.Proxy.newProxyInstance(
                          ann.getClassLoader(),
                          new Class<?>[] {ann},
                          (ap, am, aa) -> "value".equals(am.getName()) ? "/x" : null);
                    }
                    return null;
                  });
      assertThat(RouteMetadata.resolveVerb(exec)).isNotNull();
    }

    var coreExt = new io.kestrel.aot.core.CoreAotExtension();
    assertThat(coreExt.hasErrors()).isFalse();
    assertThat(new io.kestrel.aot.core.AppHygieneAotExtension().hasErrors()).isFalse();
    assertThat(new io.kestrel.aot.core.ConfigPrefixAotExtension().hasErrors()).isFalse();
    assertThat(new io.kestrel.aot.core.RouteAnnotationExtension().hasErrors()).isFalse();
  }
}
