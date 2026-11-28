package io.kestrel.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.NullUnmarked;
import org.junit.jupiter.api.Test;

class NullSafetyAndHygieneArchTest {

  private static final JavaClasses PRODUCTION_CLASSES =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .importPackages("io.kestrel");

  private static final List<String> FRAMEWORK_PACKAGES =
      List.of(
          "io.kestrel",
          "io.kestrel.concurrency",
          "io.kestrel.exception",
          "io.kestrel.helidon",
          "io.kestrel.http",
          "io.kestrel.logging",
          "io.kestrel.media",
          "io.kestrel.routing",
          "io.kestrel.media.json",
          "io.kestrel.json",
          "io.kestrel.config",
          "io.kestrel.cors",
          "io.kestrel.httpclient",
          "io.kestrel.jdbc",
          "io.kestrel.mapping",
          "io.kestrel.observability",
          "io.kestrel.security",
          "io.kestrel.staticfiles",
          "io.kestrel.validation",
          "io.kestrel.aot",
          "io.kestrel.aot.annotations",
          "io.kestrel.aot.api",
          "io.kestrel.aot.media",
          "io.kestrel.aot.media.json",
          "io.kestrel.aot.media.json.extension",
          "io.kestrel.aot.config",
          "io.kestrel.aot.features.config",
          "io.kestrel.aot.cors",
          "io.kestrel.aot.features.cors",
          "io.kestrel.aot.httpclient",
          "io.kestrel.aot.features.httpclient",
          "io.kestrel.aot.jdbc",
          "io.kestrel.aot.features.jdbc",
          "io.kestrel.aot.mapping",
          "io.kestrel.aot.features.mapping",
          "io.kestrel.aot.observability",
          "io.kestrel.aot.features.observability",
          "io.kestrel.openapi",
          "io.kestrel.aot.openapi",
          "io.kestrel.aot.features.openapi",
          "io.kestrel.scheduling",
          "io.kestrel.aot.scheduling",
          "io.kestrel.aot.features.scheduling",
          "io.kestrel.aot.security",
          "io.kestrel.aot.features.security",
          "io.kestrel.aot.staticfiles",
          "io.kestrel.aot.features.staticfiles",
          "io.kestrel.aot.validation",
          "io.kestrel.aot.features.validation",
          "io.kestrel.testing",
          "io.kestrel.aot.testing");

  @Test
  void allFrameworkProductionClassesMustNotUseNullUnmarked() {
    noClasses()
        .that()
        .resideInAPackage("io.kestrel..")
        .and()
        .resideOutsideOfPackages("io.kestrel.example..", "io.kestrel.perf..")
        .should()
        .beAnnotatedWith(NullUnmarked.class)
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void allFrameworkPackagesMustBeNullMarked() throws ClassNotFoundException {
    for (String pkg : FRAMEWORK_PACKAGES) {
      Class<?> packageInfo = Class.forName(pkg + ".package-info");
      assertThat(packageInfo.isAnnotationPresent(NullMarked.class))
          .as("Package %s must be annotated with @NullMarked", pkg)
          .isTrue();
    }
  }

  @Test
  void runtimeClassesMustNotDeclareOptionalFields() {
    noFields()
        .that()
        .areDeclaredInClassesThat()
        .resideInAPackage("io.kestrel..")
        .and()
        .areDeclaredInClassesThat()
        .resideOutsideOfPackages("io.kestrel.aot..", "io.kestrel.example..", "io.kestrel.testing..")
        .should()
        .haveRawType(Optional.class)
        .check(PRODUCTION_CLASSES);
  }
}
