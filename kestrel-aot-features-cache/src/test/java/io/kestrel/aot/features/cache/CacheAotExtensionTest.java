package io.kestrel.aot.features.cache;

import static com.google.testing.compile.CompilationSubject.assertThat;

import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class CacheAotExtensionTest {

  @Test
  void generatesFactoryAndWiresNamedCachesWithLifecycleShutdown() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.cache.CacheSpec;

            @Kestrel
            @CacheSpec(name = "users", maxSize = 500, ttl = "PT10M", keyType = String.class, valueType = String.class)
            @CacheSpec(name = "sessions")
            public class App {}
            """);

    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.UserRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Named;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.cache.Cache;

            @Path("/users")
            public final class UserRoutes {
              private final Cache<String, String> users;

              public UserRoutes(@Named("users") Cache<String, String> users) {
                this.users = users;
              }

              @Get("/ping")
              @Text
              public String ping() {
                return users.get("k", () -> "ok");
              }
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, controller);
    assertThat(compilation).succeeded();

    assertThat(compilation)
        .generatedSourceFile("com.example.App_CacheFactory")
        .contentsAsUtf8String()
        .contains(
            "Cache.<String, String>builder(\"users\").maxSize(500).ttl(Duration.ofSeconds(600L)).build()");

    var appSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.App_AotApplication")
            .contentsAsUtf8String();
    appSource.contains("builder.addComponent(");
    appSource.contains("new UserRoutes(");
  }

  @Test
  void supportsCacheSpecOnFactoryClass() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class App {}
            """);

    JavaFileObject config =
        JavaFileObjects.forSourceString(
            "com.example.CacheConfig",
            """
            package com.example;

            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.cache.CacheSpec;

            @Factory
            @CacheSpec(name = "tokens", maxSize = 200, ttl = "PT1M")
            public class CacheConfig {}
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app, config);
    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.CacheConfig_CacheFactory")
        .contentsAsUtf8String()
        .contains("@Named(\"tokens\")");
  }

  @Test
  void rejectsInvalidCacheSpecDeclarationsAtCompileTime() {
    JavaFileObject invalidOwner =
        JavaFileObjects.forSourceString(
            "com.example.PlainClass",
            """
            package com.example;

            import io.kestrel.aot.cache.CacheSpec;

            @CacheSpec(name = "bad")
            public class PlainClass {}
            """);
    assertThat(Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(invalidOwner))
        .failed();

    JavaFileObject badSpecs =
        JavaFileObjects.forSourceString(
            "com.example.BadApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.cache.CacheSpec;

            @Kestrel
            @CacheSpec(name = " ", maxSize = 10)
            @CacheSpec(name = "dup", maxSize = 0)
            @CacheSpec(name = "dup", ttl = "not-a-duration")
            @CacheSpec(name = "zero-ttl", ttl = "PT0S")
            @CacheSpec(name = "neg-ttl", ttl = "-PT1M")
            @CacheSpec(name = "empty-ttl", ttl = " ")
            @CacheSpec(name = "prim", keyType = int.class)
            @CacheSpec(name = "prim-val", valueType = double.class)
            public class BadApp {}
            """);
    Compilation bad = Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(badSpecs);
    assertThat(bad).failed();
    assertThat(bad).hadErrorContaining("must not be blank");
    assertThat(bad).hadErrorContaining("maxSize must be >= 1");
    assertThat(bad).hadErrorContaining("Duplicate @CacheSpec name");
    assertThat(bad).hadErrorContaining("positive ISO-8601 duration");
    assertThat(bad).hadErrorContaining("must be reference types");
  }
}
