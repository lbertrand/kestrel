package io.kestrel.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import com.tngtech.archunit.core.domain.JavaClass;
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
    Set<String> discoveredPackages = new TreeSet<>();
    for (JavaClass javaClass : PRODUCTION_CLASSES) {
      String pkg = javaClass.getPackageName();
      if (!pkg.startsWith("io.kestrel.example") && !pkg.startsWith("io.kestrel.perf")) {
        discoveredPackages.add(pkg);
      }
    }
    assertThat(discoveredPackages).isNotEmpty();
    for (String pkg : discoveredPackages) {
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
