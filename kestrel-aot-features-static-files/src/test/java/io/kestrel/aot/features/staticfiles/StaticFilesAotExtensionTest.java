package io.kestrel.aot.features.staticfiles;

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

class StaticFilesAotExtensionTest {

  private List<File> getTestClasspath() {
    return Arrays.stream(System.getProperty("java.class.path").split(File.pathSeparator))
        .map(File::new)
        .collect(Collectors.toList());
  }

  @Test
  void shouldContributeSingleStaticFilesMappingWithDefaultContext() {
    JavaFileObject appClass =
        JavaFileObjects.forSourceLines(
            "com.example.SingleStaticApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.staticfiles.StaticFiles;",
            "@Kestrel",
            "@StaticFiles(location = \"public\")",
            "public class SingleStaticApp {}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(appClass);

    assertThat(compilation).succeeded();
    var generated =
        assertThat(compilation)
            .generatedSourceFile("com.example.SingleStaticApp_AotApplication")
            .contentsAsUtf8String();
    generated.contains("import io.kestrel.staticfiles.StaticFiles;");
    generated.contains("builder.feature(StaticFiles.fromClasspath(\"public\").at(\"/\"));");
    generated.doesNotContain("ServiceLoader");
    generated.doesNotContain("io.helidon");
  }

  @Test
  void shouldContributeRepeatableStaticFilesMappingsDirectly() {
    JavaFileObject appClass =
        JavaFileObjects.forSourceLines(
            "com.example.MultiStaticApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.staticfiles.StaticFiles;",
            "@Kestrel",
            "@StaticFiles(location = \"static\", context = \"/\")",
            "@StaticFiles(location = \"web\", context = \"/assets\")",
            "public class MultiStaticApp {}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(appClass);

    assertThat(compilation).succeeded();
    var generated =
        assertThat(compilation)
            .generatedSourceFile("com.example.MultiStaticApp_AotApplication")
            .contentsAsUtf8String();
    generated.contains(
        "builder.feature(StaticFiles.fromClasspath(\"static\").at(\"/\").and(\"web\").at(\"/assets\"));");
    generated.doesNotContain("ServiceLoader");
    generated.doesNotContain("io.helidon");
  }

  @Test
  void shouldFailValidationWhenKestrelAnnotationMissing() {
    JavaFileObject invalid =
        JavaFileObjects.forSourceLines(
            "com.example.NoKestrelApp",
            "package com.example;",
            "import io.kestrel.aot.staticfiles.StaticFiles;",
            "@StaticFiles(location = \"static\")",
            "public class NoKestrelApp {}");

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(invalid);

    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining("@StaticFiles must be declared on a class annotated with @Kestrel");
  }

  @Test
  void shouldFailValidationOnBlankLocationOrInvalidContext() {
    JavaFileObject blankLocation =
        JavaFileObjects.forSourceLines(
            "com.example.BlankLocationApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.staticfiles.StaticFiles;",
            "@Kestrel",
            "@StaticFiles(location = \"   \")",
            "public class BlankLocationApp {}");

    Compilation blankLocCompilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(blankLocation);
    assertThat(blankLocCompilation).failed();
    assertThat(blankLocCompilation).hadErrorContaining("@StaticFiles location must not be blank");

    JavaFileObject badContext =
        JavaFileObjects.forSourceLines(
            "com.example.BadContextApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.staticfiles.StaticFiles;",
            "@Kestrel",
            "@StaticFiles(location = \"static\", context = \"assets\")",
            "public class BadContextApp {}");

    Compilation badContextCompilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(badContext);
    assertThat(badContextCompilation).failed();
    assertThat(badContextCompilation)
        .hadErrorContaining("@StaticFiles context must start with '/'");

    JavaFileObject blankContext =
        JavaFileObjects.forSourceLines(
            "com.example.BlankContextApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.staticfiles.StaticFiles;",
            "@Kestrel",
            "@StaticFiles(location = \"static\", context = \"\")",
            "public class BlankContextApp {}");

    Compilation blankContextCompilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .withClasspath(getTestClasspath())
            .compile(blankContext);
    assertThat(blankContextCompilation).failed();
    assertThat(blankContextCompilation)
        .hadErrorContaining("@StaticFiles context must start with '/'");
  }

  @Test
  void shouldContributeNothingWhenNoStaticFilesPresent() {
    StaticFilesAotExtension extension = new StaticFilesAotExtension();
    assertThat(extension.contributeToApplication("builder")).isEmpty();
  }
}
