package io.kestrel.aot.features.cors;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;

import java.io.File;
import java.util.Arrays;
import java.util.stream.Collectors;
import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class CorsAotExtensionTest {

  private Iterable<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldGeneratePermissiveCorsWiring() {
    JavaFileObject app =
        JavaFileObjects.forSourceLines(
            "com.example.PermissiveApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.cors.Cors;",
            "@Kestrel",
            "@Cors(allowedOrigins = \"*\")",
            "public class PermissiveApp {}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(app);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.PermissiveApp_AotApplication")
        .contentsAsUtf8String()
        .contains("builder.feature(Cors.permissive());");
  }

  @Test
  void shouldGenerateCustomCorsWiringWithAllAttributes() {
    JavaFileObject app =
        JavaFileObjects.forSourceLines(
            "com.example.CustomCorsApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.cors.Cors;",
            "@Kestrel",
            "@Cors(",
            "  allowedOrigins = {\"https://app.example.com\", \"https://admin.example.com\"},",
            "  allowedMethods = {\"GET\", \"POST\"},",
            "  allowedHeaders = {\"Content-Type\", \"Authorization\"},",
            "  exposedHeaders = {\"X-Job-ID\"},",
            "  allowCredentials = true,",
            "  maxAgeSeconds = 3600",
            ")",
            "public class CustomCorsApp {}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(app);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.CustomCorsApp_AotApplication")
        .contentsAsUtf8String()
        .contains(
            "builder.feature(Cors.allowOrigins(\"https://app.example.com\","
                + " \"https://admin.example.com\").allowMethods(\"GET\","
                + " \"POST\").allowHeaders(\"Content-Type\", \"Authorization\")"
                + ".exposeHeaders(\"X-Job-ID\").allowCredentials(true)"
                + ".maxAge(Duration.ofSeconds(3600L)));");
  }

  @Test
  void shouldAllowZeroMaxAgeAndMinimalOriginConfig() {
    JavaFileObject app =
        JavaFileObjects.forSourceLines(
            "com.example.MinimalCorsApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.cors.Cors;",
            "@Kestrel",
            "@Cors(allowedOrigins = \"https://app.example.com\", maxAgeSeconds = 0)",
            "public class MinimalCorsApp {}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(app);

    assertThat(compilation).succeeded();
    assertThat(compilation)
        .generatedSourceFile("com.example.MinimalCorsApp_AotApplication")
        .contentsAsUtf8String()
        .contains(
            "builder.feature(Cors.allowOrigins(\"https://app.example.com\")"
                + ".maxAge(Duration.ofSeconds(0L)));");
  }

  @Test
  void shouldNotUsePermissivePresetWhenWildcardOriginHasCustomSettings() {
    Compilation withMethods =
        compileSingle(
            "com.example.WildcardMethodsApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.cors.Cors;",
            "@Kestrel @Cors(allowedOrigins = \"*\", allowedMethods = {\"GET\"})",
            "public class WildcardMethodsApp {}");
    assertThat(withMethods).succeeded();
    assertThat(withMethods)
        .generatedSourceFile("com.example.WildcardMethodsApp_AotApplication")
        .contentsAsUtf8String()
        .contains("builder.feature(Cors.allowOrigins(\"*\").allowMethods(\"GET\"));");

    Compilation withHeaders =
        compileSingle(
            "com.example.WildcardHeadersApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.cors.Cors;",
            "@Kestrel @Cors(allowedOrigins = \"*\", allowedHeaders = {\"X-Id\"})",
            "public class WildcardHeadersApp {}");
    assertThat(withHeaders).succeeded();
    assertThat(withHeaders)
        .generatedSourceFile("com.example.WildcardHeadersApp_AotApplication")
        .contentsAsUtf8String()
        .contains("builder.feature(Cors.allowOrigins(\"*\").allowHeaders(\"X-Id\"));");

    Compilation withExposed =
        compileSingle(
            "com.example.WildcardExposedApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.cors.Cors;",
            "@Kestrel @Cors(allowedOrigins = \"*\", exposedHeaders = {\"X-Id\"}, maxAgeSeconds = 60)",
            "public class WildcardExposedApp {}");
    assertThat(withExposed).succeeded();
    assertThat(withExposed)
        .generatedSourceFile("com.example.WildcardExposedApp_AotApplication")
        .contentsAsUtf8String()
        .contains(
            "builder.feature(Cors.allowOrigins(\"*\").exposeHeaders(\"X-Id\")"
                + ".maxAge(Duration.ofSeconds(60L)));");
  }

  @Test
  void shouldFailValidationForInvalidCorsDeclarations() {
    Compilation withoutKestrel =
        compileSingle(
            "com.example.NoKestrelApp",
            "package com.example;",
            "import io.kestrel.aot.cors.Cors;",
            "@Cors(allowedOrigins = \"*\")",
            "public class NoKestrelApp {}");
    assertThat(withoutKestrel).failed();
    assertThat(withoutKestrel)
        .hadErrorContaining("@Cors must be declared on a class annotated with @Kestrel");

    Compilation duplicate =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(
                JavaFileObjects.forSourceLines(
                    "com.example.AppOne",
                    "package com.example;",
                    "import io.kestrel.aot.annotations.Kestrel;",
                    "import io.kestrel.aot.cors.Cors;",
                    "@Kestrel @Cors(allowedOrigins = \"*\") public class AppOne {}"),
                JavaFileObjects.forSourceLines(
                    "com.example.AppTwo",
                    "package com.example;",
                    "import io.kestrel.aot.annotations.Kestrel;",
                    "import io.kestrel.aot.cors.Cors;",
                    "@Kestrel @Cors(allowedOrigins = \"*\") public class AppTwo {}"));
    assertThat(duplicate).failed();
    assertThat(duplicate).hadErrorContaining("Duplicate @Cors");

    Compilation emptyOrigins =
        compileSingle(
            "com.example.EmptyOriginsApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.cors.Cors;",
            "@Kestrel @Cors public class EmptyOriginsApp {}");
    assertThat(emptyOrigins).failed();
    assertThat(emptyOrigins).hadErrorContaining("@Cors allowedOrigins must not be empty");

    Compilation blankOrigin =
        compileSingle(
            "com.example.BlankOriginApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.cors.Cors;",
            "@Kestrel @Cors(allowedOrigins = \"  \") public class BlankOriginApp {}");
    assertThat(blankOrigin).failed();
    assertThat(blankOrigin)
        .hadErrorContaining("@Cors allowedOrigins must not contain blank entries");

    Compilation blankHeader =
        compileSingle(
            "com.example.BlankHeaderApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.cors.Cors;",
            "@Kestrel @Cors(allowedOrigins = \"*\", allowedHeaders = \" \")",
            "public class BlankHeaderApp {}");
    assertThat(blankHeader).failed();
    assertThat(blankHeader)
        .hadErrorContaining("@Cors allowedHeaders must not contain blank entries");

    Compilation wildcardCredentials =
        compileSingle(
            "com.example.WildcardCredsApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.cors.Cors;",
            "@Kestrel @Cors(allowedOrigins = \"*\", allowCredentials = true)",
            "public class WildcardCredsApp {}");
    assertThat(wildcardCredentials).failed();
    assertThat(wildcardCredentials)
        .hadErrorContaining("allowCredentials = true cannot be combined with wildcard '*'");

    Compilation negativeMaxAge =
        compileSingle(
            "com.example.NegMaxAgeApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.cors.Cors;",
            "@Kestrel @Cors(allowedOrigins = \"*\", maxAgeSeconds = -2)",
            "public class NegMaxAgeApp {}");
    assertThat(negativeMaxAge).failed();
    assertThat(negativeMaxAge).hadErrorContaining("@Cors maxAgeSeconds must be >= -1");
  }

  private Compilation compileSingle(String className, String... lines) {
    return javac()
        .withProcessors(new KestrelAotProcessor())
        .withClasspath(getTestClasspath())
        .compile(JavaFileObjects.forSourceLines(className, lines));
  }
}
