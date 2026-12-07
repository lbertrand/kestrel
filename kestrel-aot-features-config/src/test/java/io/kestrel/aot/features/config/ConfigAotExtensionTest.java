package io.kestrel.aot.features.config;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class ConfigAotExtensionTest {

  private List<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldContributeSingleWatchedFileAndDirectoryConfigDirectly() {
    JavaFileObject appClass =
        JavaFileObjects.forSourceLines(
            "com.example.WatchedApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.config.ConfigSource;",
            "@Kestrel",
            "@ConfigSource(file = \"/etc/app/config.yaml\", watch = true)",
            "@ConfigSource(directory = \"/etc/secrets\", optional = true)",
            "@ConfigSource(classpath = \"application.yaml\", optional = true)",
            "public class WatchedApp {}");

    Compilation compilation = compile(appClass);
    assertThat(compilation).succeeded();

    var generated =
        assertThat(compilation)
            .generatedSourceFile("com.example.WatchedApp_AotApplication")
            .contentsAsUtf8String();
    generated.contains("import io.kestrel.config.DynamicConfig;");
    generated.contains("import java.nio.file.Path;");
    generated.contains(
        "var startupConfig = DynamicConfig.builder().watchFiles()"
            + ".file(Path.of(\"/etc/app/config.yaml\"))"
            + ".optionalDirectory(Path.of(\"/etc/secrets\"))"
            + ".optionalClasspath(\"application.yaml\").build();");
    generated.contains("builder.config(startupConfig);");
    generated.doesNotContain("ServiceLoader");
    generated.doesNotContain("io.helidon");
  }

  @Test
  void shouldContributePolledRepeatableSourcesAcrossSecondsMillisAndNanos() {
    JavaFileObject polledSeconds =
        JavaFileObjects.forSourceLines(
            "com.example.PolledSecApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.config.ConfigSource;",
            "@Kestrel",
            "@ConfigSource(file = \"local.yaml\", optional = true, pollInterval = \"2s\")",
            "@ConfigSource(directory = \"/etc/cm\", pollInterval = \"2s\")",
            "@ConfigSource(url = \"https://config.internal/app.yaml\", pollInterval = \"2s\")",
            "@ConfigSource(url = \"https://config.internal/fallback.yaml\", optional = true)",
            "@ConfigSource(classpath = \"defaults.properties\")",
            "public class PolledSecApp {}");

    Compilation secComp = compile(polledSeconds);
    assertThat(secComp).succeeded();
    var secCode =
        assertThat(secComp)
            .generatedSourceFile("com.example.PolledSecApp_AotApplication")
            .contentsAsUtf8String();
    secCode.contains("import java.net.URI;");
    secCode.contains("import java.time.Duration;");
    secCode.contains(
        "var startupConfig = DynamicConfig.builder().pollEvery(Duration.ofSeconds(2L))"
            + ".optionalFile(Path.of(\"local.yaml\"))"
            + ".directory(Path.of(\"/etc/cm\"))"
            + ".url(URI.create(\"https://config.internal/app.yaml\"))"
            + ".optionalUrl(URI.create(\"https://config.internal/fallback.yaml\"))"
            + ".classpath(\"defaults.properties\").build();");
    secCode.contains("builder.config(startupConfig);");

    Compilation msComp =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.PolledMsApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(file = \"a.yaml\", pollInterval = \"250ms\")",
                "public class PolledMsApp {}"));
    assertThat(msComp).succeeded();
    assertThat(msComp)
        .generatedSourceFile("com.example.PolledMsApp_AotApplication")
        .contentsAsUtf8String()
        .contains(".pollEvery(Duration.ofMillis(250L))");

    Compilation nsComp =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.PolledNsApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(file = \"a.yaml\", pollInterval = \"PT0.0000005S\")",
                "public class PolledNsApp {}"));
    assertThat(nsComp).succeeded();
    assertThat(nsComp)
        .generatedSourceFile("com.example.PolledNsApp_AotApplication")
        .contentsAsUtf8String()
        .contains(".pollEvery(Duration.ofNanos(500L))");
  }

  @Test
  void shouldFailValidationWhenKestrelMissingOrSourceSelectionInvalid() {
    Compilation noKestrel =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.NoKestrelConfigApp",
                "package com.example;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@ConfigSource(classpath = \"application.yaml\")",
                "public class NoKestrelConfigApp {}"));
    assertThat(noKestrel).failed();
    assertThat(noKestrel)
        .hadErrorContaining("@ConfigSource must be declared on a class annotated with @Kestrel");

    Compilation noSource =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.EmptySourceApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource",
                "public class EmptySourceApp {}"));
    assertThat(noSource).failed();
    assertThat(noSource)
        .hadErrorContaining(
            "@ConfigSource must specify exactly one of file, directory, classpath, or url");

    Compilation multiSource =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.MultiSourceApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(file = \"a.yaml\", classpath = \"b.yaml\")",
                "public class MultiSourceApp {}"));
    assertThat(multiSource).failed();
    assertThat(multiSource)
        .hadErrorContaining(
            "@ConfigSource must specify exactly one of file, directory, classpath, or url");

    Compilation badUrl =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.BadUrlApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(url = \"not a valid url\")",
                "public class BadUrlApp {}"));
    assertThat(badUrl).failed();
    assertThat(badUrl).hadErrorContaining("@ConfigSource url is invalid");
  }

  @Test
  void shouldFailValidationOnInvalidRefreshOptions() {
    Compilation cpWatch =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.CpWatchApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(classpath = \"app.yaml\", watch = true)",
                "public class CpWatchApp {}"));
    assertThat(cpWatch).failed();
    assertThat(cpWatch)
        .hadErrorContaining("@ConfigSource watch/pollInterval is not supported on classpath");

    Compilation cpPoll =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.CpPollApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(classpath = \"app.yaml\", pollInterval = \"1s\")",
                "public class CpPollApp {}"));
    assertThat(cpPoll).failed();
    assertThat(cpPoll)
        .hadErrorContaining("@ConfigSource watch/pollInterval is not supported on classpath");

    Compilation urlWatch =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.UrlWatchApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(url = \"https://example.com/cfg.yaml\", watch = true)",
                "public class UrlWatchApp {}"));
    assertThat(urlWatch).failed();
    assertThat(urlWatch).hadErrorContaining("@ConfigSource watch is not supported on url");

    Compilation sameCombined =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.SameCombinedApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(file = \"a.yaml\", watch = true, pollInterval = \"1s\")",
                "public class SameCombinedApp {}"));
    assertThat(sameCombined).failed();
    assertThat(sameCombined)
        .hadErrorContaining("@ConfigSource cannot combine watch = true with pollInterval");

    Compilation crossWatchThenPoll =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.CrossWpApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(file = \"a.yaml\", watch = true)",
                "@ConfigSource(file = \"b.yaml\", pollInterval = \"1s\")",
                "public class CrossWpApp {}"));
    assertThat(crossWatchThenPoll).failed();
    assertThat(crossWatchThenPoll)
        .hadErrorContaining("@ConfigSource cannot combine watch = true with pollInterval");

    Compilation crossPollThenWatch =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.CrossPwApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(file = \"a.yaml\", pollInterval = \"1s\")",
                "@ConfigSource(file = \"b.yaml\", watch = true)",
                "public class CrossPwApp {}"));
    assertThat(crossPollThenWatch).failed();
    assertThat(crossPollThenWatch)
        .hadErrorContaining("@ConfigSource cannot combine watch = true with pollInterval");

    Compilation zeroPoll =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.ZeroPollApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(file = \"a.yaml\", pollInterval = \"0s\")",
                "public class ZeroPollApp {}"));
    assertThat(zeroPoll).failed();
    assertThat(zeroPoll)
        .hadErrorContaining("@ConfigSource pollInterval must be a positive duration");

    Compilation badPoll =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.BadPollApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(file = \"a.yaml\", pollInterval = \"soon\")",
                "public class BadPollApp {}"));
    assertThat(badPoll).failed();
    assertThat(badPoll)
        .hadErrorContaining("@ConfigSource pollInterval must be a positive duration");

    Compilation conflictingPoll =
        compile(
            JavaFileObjects.forSourceLines(
                "com.example.ConflictPollApp",
                "package com.example;",
                "import io.kestrel.aot.annotations.Kestrel;",
                "import io.kestrel.aot.config.ConfigSource;",
                "@Kestrel",
                "@ConfigSource(file = \"a.yaml\", pollInterval = \"1s\")",
                "@ConfigSource(file = \"b.yaml\", pollInterval = \"5s\")",
                "public class ConflictPollApp {}"));
    assertThat(conflictingPoll).failed();
    assertThat(conflictingPoll).hadErrorContaining("Conflicting @ConfigSource pollInterval values");
  }

  @Test
  void shouldContributeNothingWhenNoConfigSourcesPresent() {
    ConfigAotExtension extension = new ConfigAotExtension();
    assertThat(extension.contributeToApplication("builder")).isEmpty();
  }

  private Compilation compile(JavaFileObject... files) {
    return javac()
        .withProcessors(new KestrelAotProcessor())
        .withClasspath(getTestClasspath())
        .compile(files);
  }
}
