package io.kestrel.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Type;
import java.util.ServiceLoader;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * Enforces Kestrel's Strict Zero-Reflection Discipline and Direct Invocation Rule across both
 * programmatic and AOT production modules.
 */
class ZeroReflectionArchTest {

  private static final JavaClasses PRODUCTION_CLASSES =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .importPackages("io.kestrel");

  @Test
  void productionCodeOutsideJsonMediaMustNotDependOnJavaLangReflect() {
    noClasses()
        .that()
        .resideInAPackage("io.kestrel..")
        .and()
        .resideOutsideOfPackages(
            "io.kestrel.testing..", "io.kestrel.aot.testing..", "io.kestrel.media.json..")
        .should()
        .dependOnClassesThat()
        .resideInAPackage("java.lang.reflect..")
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void jsonMediaMayOnlyUseTypeDescriptorFromJavaLangReflect() {
    noClasses()
        .that()
        .resideInAPackage("io.kestrel.media.json..")
        .should()
        .dependOnClassesThat(disallowedJsonReflectType())
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void productionCodeMustNotInvokeClassForNameOrReflectiveLookupMethods() {
    noClasses()
        .that()
        .resideInAPackage("io.kestrel..")
        .and()
        .resideOutsideOfPackages("io.kestrel.testing..", "io.kestrel.aot.testing..")
        .should()
        .callMethod(Class.class, "forName", String.class)
        .orShould()
        .callMethod(Class.class, "forName", String.class, boolean.class, ClassLoader.class)
        .orShould()
        .callMethod(Class.class, "getDeclaredMethods")
        .orShould()
        .callMethod(Class.class, "getDeclaredFields")
        .orShould()
        .callMethod(Class.class, "getDeclaredConstructors")
        .orShould()
        .callMethod(Class.class, "getMethod", String.class, Class[].class)
        .orShould()
        .callMethod(Class.class, "getField", String.class)
        .orShould()
        .callMethod(Class.class, "getConstructor", Class[].class)
        .orShould()
        .callMethod(AccessibleObject.class, "setAccessible", boolean.class)
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void featureAndMediaRuntimesMustNotUseServiceLoader() {
    noClasses()
        .that()
        .resideInAnyPackage(
            "io.kestrel.config..",
            "io.kestrel.cors..",
            "io.kestrel.httpclient..",
            "io.kestrel.jdbc..",
            "io.kestrel.mapping..",
            "io.kestrel.observability..",
            "io.kestrel.openapi..",
            "io.kestrel.scheduling..",
            "io.kestrel.security..",
            "io.kestrel.staticfiles..",
            "io.kestrel.validation..",
            "io.kestrel.media.json..")
        .should()
        .dependOnClassesThat()
        .areAssignableTo(ServiceLoader.class)
        .check(PRODUCTION_CLASSES);
  }

  private static DescribedPredicate<JavaClass> disallowedJsonReflectType() {
    return new DescribedPredicate<>("java.lang.reflect type other than Type or Type[]") {
      @Override
      public boolean test(JavaClass target) {
        if (!target.getPackageName().startsWith("java.lang.reflect")) {
          return false;
        }
        return !target.isEquivalentTo(Type.class) && !target.isEquivalentTo(Type[].class);
      }
    };
  }
}
