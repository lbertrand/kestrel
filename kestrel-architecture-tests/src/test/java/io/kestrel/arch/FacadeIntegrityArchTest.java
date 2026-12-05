package io.kestrel.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import java.util.ArrayList;
import java.util.List;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition;
import org.junit.jupiter.api.Test;

/**
 * Enforces Kestrel's Facade Integrity rule: underlying Helidon and Avaje types must never leak into
 * public {@code io.kestrel.*} API signatures or core/AOT-API packages.
 */
class FacadeIntegrityArchTest {

  private static final JavaClasses PRODUCTION_CLASSES =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .importPackages("io.kestrel");

  @Test
  void publicApiSignaturesMustNotExposeHelidonOrAvajeTypes() {
    ArchRuleDefinition.classes()
        .that()
        .resideInAPackage("io.kestrel..")
        .and()
        .resideOutsideOfPackage("io.kestrel.helidon..")
        .and()
        .arePublic()
        .should(notExposeImplementationTypesInPublicSignatures())
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void coreAndLibraryAgnosticPackagesMustNotDependOnHelidonOrAvaje() {
    noClasses()
        .that()
        .resideInAnyPackage(
            "io.kestrel",
            "io.kestrel.concurrency..",
            "io.kestrel.http..",
            "io.kestrel.logging..",
            "io.kestrel.media",
            "io.kestrel.exception..",
            "io.kestrel.routing..",
            "io.kestrel.validation..",
            "io.kestrel.httpclient..",
            "io.kestrel.jdbc..",
            "io.kestrel.mapping..",
            "io.kestrel.messaging..",
            "io.kestrel.openapi..",
            "io.kestrel.scheduling..",
            "io.kestrel.security..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("io.helidon..", "io.avaje..")
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void aotApiPackagesMustRemainLibraryAgnostic() {
    noClasses()
        .that()
        .resideInAnyPackage(
            "io.kestrel.aot.annotations..",
            "io.kestrel.aot.api..",
            "io.kestrel.json..",
            "io.kestrel.aot.config..",
            "io.kestrel.aot.cors..",
            "io.kestrel.aot.httpclient..",
            "io.kestrel.aot.jdbc..",
            "io.kestrel.aot.mapping..",
            "io.kestrel.aot.messaging..",
            "io.kestrel.aot.observability..",
            "io.kestrel.aot.openapi..",
            "io.kestrel.aot.scheduling..",
            "io.kestrel.aot.security..",
            "io.kestrel.aot.staticfiles..",
            "io.kestrel.aot.validation..",
            "io.kestrel.aot.websocket..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("io.helidon..", "io.avaje..", "com.zaxxer.hikari..")
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void runtimeModulesMustNotDependOnJavaPoetOrAutoService() {
    noClasses()
        .that()
        .resideInAPackage("io.kestrel..")
        .and()
        .resideOutsideOfPackages("io.kestrel.aot..", "io.kestrel.example..")
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("com.palantir.javapoet..", "com.google.auto.service..")
        .check(PRODUCTION_CLASSES);
  }

  private static ArchCondition<JavaClass> notExposeImplementationTypesInPublicSignatures() {
    return new ArchCondition<>("not expose io.helidon.* or io.avaje.* in public API signatures") {
      @Override
      public void check(JavaClass item, ConditionEvents events) {
        checkPublicFields(item, events);
        checkPublicConstructors(item, events);
        checkPublicMethods(item, events);
      }
    };
  }

  private static void checkPublicFields(JavaClass item, ConditionEvents events) {
    for (JavaField field : item.getFields()) {
      if (!field.getModifiers().contains(JavaModifier.PUBLIC)) {
        continue;
      }
      if (isLeakedType(item, field.getRawType())) {
        events.add(
            SimpleConditionEvent.violated(
                field,
                field.getFullName() + " exposes leaked type " + field.getRawType().getName()));
      }
    }
  }

  private static void checkPublicConstructors(JavaClass item, ConditionEvents events) {
    for (JavaConstructor ctor : item.getConstructors()) {
      if (!ctor.getModifiers().contains(JavaModifier.PUBLIC)) {
        continue;
      }
      for (JavaClass paramType : ctor.getRawParameterTypes()) {
        if (isLeakedType(item, paramType)) {
          events.add(
              SimpleConditionEvent.violated(
                  ctor,
                  ctor.getFullName() + " exposes leaked parameter type " + paramType.getName()));
        }
      }
    }
  }

  private static void checkPublicMethods(JavaClass item, ConditionEvents events) {
    for (JavaMethod method : item.getMethods()) {
      if (!method.getModifiers().contains(JavaModifier.PUBLIC)) {
        continue;
      }
      if ("helidonFeature".equals(method.getName())
          && item.isAssignableTo("io.kestrel.helidon.HelidonServerFeature")) {
        continue;
      }
      List<JavaClass> signatureTypes = new ArrayList<>(method.getRawParameterTypes());
      signatureTypes.add(method.getRawReturnType());
      for (JavaClass type : signatureTypes) {
        if (isLeakedType(item, type)) {
          events.add(
              SimpleConditionEvent.violated(
                  method, method.getFullName() + " exposes leaked type " + type.getName()));
        }
      }
    }
  }

  private static boolean isLeakedType(JavaClass owner, JavaClass type) {
    String name = type.getName();
    if (name.startsWith("io.helidon.") || name.startsWith("io.avaje.")) {
      return true;
    }
    return name.startsWith("java.net.http.")
        && !owner.getPackageName().startsWith("io.kestrel.testing");
  }
}
