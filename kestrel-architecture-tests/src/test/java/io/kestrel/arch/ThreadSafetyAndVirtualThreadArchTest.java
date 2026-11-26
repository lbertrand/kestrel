package io.kestrel.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.concurrent.Executors;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * Enforces virtual-thread hygiene and thread-safety invariants across Kestrel production modules
 * (Java 25 {@link ScopedValue} over {@link ThreadLocal}, no mutable static globals, no {@code
 * synchronized} runtime methods, and no unbounded legacy platform thread pools).
 */
class ThreadSafetyAndVirtualThreadArchTest {

  private static final JavaClasses PRODUCTION_CLASSES =
      new ClassFileImporter()
          .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .importPackages("io.kestrel");

  @Test
  void productionCodeMustNotUseThreadLocal() {
    noClasses()
        .that()
        .resideInAPackage("io.kestrel..")
        .should()
        .dependOnClassesThat()
        .areAssignableTo(ThreadLocal.class)
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void frameworkModulesMustNotDeclareNonFinalStaticFields() {
    fields()
        .that()
        .areStatic()
        .and()
        .areDeclaredInClassesThat()
        .resideInAPackage("io.kestrel..")
        .and()
        .areDeclaredInClassesThat()
        .resideOutsideOfPackage("io.kestrel.example..")
        .and(nonSyntheticField())
        .should()
        .beFinal()
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void productionCodeMustNotHoldMutableCollectionOrDateFormatInStaticFields() {
    noFields()
        .that()
        .areStatic()
        .and()
        .areDeclaredInClassesThat()
        .resideInAPackage("io.kestrel..")
        .should()
        .haveRawType(HashMap.class)
        .orShould()
        .haveRawType(ArrayList.class)
        .orShould()
        .haveRawType(HashSet.class)
        .orShould()
        .haveRawType(LinkedHashMap.class)
        .orShould()
        .haveRawType(LinkedList.class)
        .orShould()
        .haveRawType(SimpleDateFormat.class)
        .orShould()
        .haveRawType(DateFormat.class)
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void runtimeModulesMustNotDeclareSynchronizedMethods() {
    methods()
        .that()
        .areDeclaredInClassesThat()
        .resideInAnyPackage(
            "io.kestrel",
            "io.kestrel.helidon..",
            "io.kestrel.http..",
            "io.kestrel.media..",
            "io.kestrel.exception..",
            "io.kestrel.routing..",
            "io.kestrel.config..",
            "io.kestrel.cors..",
            "io.kestrel.httpclient..",
            "io.kestrel.jdbc..",
            "io.kestrel.mapping..",
            "io.kestrel.observability..",
            "io.kestrel.security..",
            "io.kestrel.staticfiles..",
            "io.kestrel.validation..")
        .should()
        .notHaveModifier(JavaModifier.SYNCHRONIZED)
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void productionCodeMustNotCreateLegacyMultiThreadPools() {
    noClasses()
        .that()
        .resideInAPackage("io.kestrel..")
        .should()
        .callMethod(Executors.class, "newFixedThreadPool", int.class)
        .orShould()
        .callMethod(Executors.class, "newCachedThreadPool")
        .orShould()
        .callMethod(Executors.class, "newWorkStealingPool")
        .orShould()
        .callMethod(Executors.class, "newScheduledThreadPool", int.class)
        .check(PRODUCTION_CLASSES);
  }

  private static DescribedPredicate<JavaField> nonSyntheticField() {
    return new DescribedPredicate<>("non-synthetic field") {
      @Override
      public boolean test(JavaField field) {
        return !field.getModifiers().contains(JavaModifier.SYNTHETIC)
            && !field.getName().startsWith("$");
      }
    };
  }
}
