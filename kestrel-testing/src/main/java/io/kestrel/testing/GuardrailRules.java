package io.kestrel.testing;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import io.kestrel.testing.KestrelGuardrails.Rule;
import io.kestrel.testing.KestrelGuardrails.Violation;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.PackageMatcher;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;

/** Internal ArchUnit rule runner backing {@link KestrelGuardrails}. */
final class GuardrailRules {

  private static final String THREAD_LOCAL = "java.lang.ThreadLocal";
  private static final String EXECUTORS = "java.util.concurrent.Executors";

  private GuardrailRules() {}

  static List<Violation> evaluate(
      List<String> basePackages,
      List<Class<?>> targetClasses,
      EnumSet<Rule> rules,
      Set<String> excludedPackages,
      boolean includeTests) {
    JavaClasses imported = importClasses(basePackages, targetClasses, includeTests);
    JavaClasses filtered = filterClasses(imported, excludedPackages);
    if (filtered.isEmpty()) {
      String scope = basePackages.isEmpty() ? targetClasses.toString() : basePackages.toString();
      throw new IllegalStateException("KestrelGuardrails found no classes to check for " + scope);
    }

    List<Violation> violations = new ArrayList<>();
    for (Rule rule : rules) {
      collectRuleViolations(rule, filtered, violations);
    }
    return List.copyOf(violations);
  }

  private static JavaClasses importClasses(
      List<String> basePackages, List<Class<?>> targetClasses, boolean includeTests) {
    ClassFileImporter importer = new ClassFileImporter();
    if (!includeTests) {
      importer = importer.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS);
    }
    if (!targetClasses.isEmpty()) {
      return importer.importClasses(targetClasses);
    }
    return importer.importPackages(basePackages.toArray(String[]::new));
  }

  private static JavaClasses filterClasses(JavaClasses imported, Set<String> excludedPackages) {
    List<PackageMatcher> matchers = excludedPackages.stream().map(PackageMatcher::of).toList();
    return imported.that(
        new DescribedPredicate<>("non-generated user classes") {
          @Override
          public boolean test(JavaClass clazz) {
            if (isGeneratedAdapter(clazz)) {
              return false;
            }
            for (PackageMatcher matcher : matchers) {
              if (matcher.matches(clazz.getPackageName())) {
                return false;
              }
            }
            return true;
          }
        });
  }

  private static boolean isGeneratedAdapter(JavaClass clazz) {
    if (clazz.isAnnotatedWith("io.avaje.jsonb.spi.Generated")) {
      return true;
    }
    String simpleName = clazz.getSimpleName();
    if (simpleName.endsWith("JsonAdapter") && clazz.isAssignableTo("io.avaje.json.JsonAdapter")) {
      return true;
    }
    return "GeneratedJsonComponent".equals(simpleName)
        && clazz.isAssignableTo("io.avaje.jsonb.spi.GeneratedComponent");
  }

  private static void collectRuleViolations(
      Rule rule, JavaClasses classes, List<Violation> violations) {
    for (ArchRule archRule : archRulesFor(rule)) {
      EvaluationResult result = archRule.evaluate(classes);
      if (result.hasViolation()) {
        for (String detail : result.getFailureReport().getDetails()) {
          violations.add(new Violation(rule, detail));
        }
      }
    }
  }

  private static List<ArchRule> archRulesFor(Rule rule) {
    return switch (rule) {
      case NO_SYNCHRONIZED_METHODS -> List.of(noSynchronizedMethods());
      case NO_THREAD_LOCAL -> List.of(noThreadLocal());
      case NO_LEGACY_THREAD_POOLS -> List.of(noLegacyThreadPools());
      case NO_MUTABLE_STATIC_FIELDS -> List.of(staticFieldsMustBeFinal(), noMutableStaticTypes());
      case NO_LEGACY_MUTABLE_OR_DATE_FIELDS -> List.of(noLegacyMutableOrDateFields());
      default -> boundaryAndFieldRulesFor(rule);
    };
  }

  private static List<ArchRule> boundaryAndFieldRulesFor(Rule rule) {
    return switch (rule) {
      case NO_PUBLIC_MUTABLE_FIELDS -> List.of(publicFieldsMustBeFinal());
      case NO_OPTIONAL_FIELDS -> List.of(noOptionalFields());
      case NO_RUNTIME_REFLECTION -> List.of(noRuntimeReflection());
      case NO_INTERNAL_FRAMEWORK_LEAKS -> List.of(noInternalFrameworkLeaks());
      case NO_STDOUT_OR_STDERR -> List.of(noStdoutOrStderr());
      default -> List.of();
    };
  }

  private static ArchRule noSynchronizedMethods() {
    return methods().should().notHaveModifier(JavaModifier.SYNCHRONIZED).allowEmptyShould(true);
  }

  private static ArchRule noThreadLocal() {
    return noClasses()
        .should()
        .dependOnClassesThat()
        .areAssignableTo(THREAD_LOCAL)
        .allowEmptyShould(true);
  }

  private static ArchRule noLegacyThreadPools() {
    return noClasses()
        .should()
        .callMethod(EXECUTORS, "newFixedThreadPool", "int")
        .orShould()
        .callMethod(EXECUTORS, "newCachedThreadPool")
        .orShould()
        .callMethod(EXECUTORS, "newWorkStealingPool")
        .orShould()
        .callMethod(EXECUTORS, "newScheduledThreadPool", "int")
        .allowEmptyShould(true);
  }

  private static ArchRule staticFieldsMustBeFinal() {
    return fields()
        .that()
        .areStatic()
        .and(nonSyntheticField())
        .should()
        .beFinal()
        .allowEmptyShould(true);
  }

  private static ArchRule noMutableStaticTypes() {
    return noFields()
        .that()
        .areStatic()
        .and(nonSyntheticField())
        .should()
        .haveRawType("java.util.HashMap")
        .orShould()
        .haveRawType("java.util.ArrayList")
        .orShould()
        .haveRawType("java.util.HashSet")
        .orShould()
        .haveRawType("java.util.LinkedHashMap")
        .orShould()
        .haveRawType("java.util.LinkedList")
        .orShould()
        .haveRawType("java.text.SimpleDateFormat")
        .orShould()
        .haveRawType("java.text.DateFormat")
        .allowEmptyShould(true);
  }

  private static ArchRule noLegacyMutableOrDateFields() {
    return noFields()
        .that(nonSyntheticField())
        .should()
        .haveRawType("java.util.Hashtable")
        .orShould()
        .haveRawType("java.util.Vector")
        .orShould()
        .haveRawType("java.util.Stack")
        .orShould()
        .haveRawType("java.util.Properties")
        .orShould()
        .haveRawType("java.text.SimpleDateFormat")
        .orShould()
        .haveRawType("java.text.DateFormat")
        .orShould()
        .haveRawType("java.util.Date")
        .orShould()
        .haveRawType("java.util.Calendar")
        .orShould()
        .haveRawType("java.sql.Date")
        .orShould()
        .haveRawType("java.sql.Timestamp")
        .orShould()
        .haveRawType("java.sql.Time")
        .allowEmptyShould(true);
  }

  private static ArchRule publicFieldsMustBeFinal() {
    return fields()
        .that()
        .arePublic()
        .and(nonSyntheticField())
        .should()
        .beFinal()
        .allowEmptyShould(true);
  }

  private static ArchRule noOptionalFields() {
    return noFields()
        .that(nonSyntheticField())
        .should()
        .haveRawType("java.util.Optional")
        .allowEmptyShould(true);
  }

  private static ArchRule noRuntimeReflection() {
    return noClasses()
        .should()
        .dependOnClassesThat(disallowedReflectType())
        .orShould()
        .callMethod("java.lang.Class", "forName", "java.lang.String")
        .orShould()
        .callMethod(
            "java.lang.Class", "forName", "java.lang.String", "boolean", "java.lang.ClassLoader")
        .orShould()
        .callMethod("java.lang.Class", "getDeclaredMethods")
        .orShould()
        .callMethod("java.lang.Class", "getDeclaredFields")
        .orShould()
        .callMethod("java.lang.Class", "getDeclaredConstructors")
        .orShould()
        .callMethod("java.lang.Class", "getMethod", "java.lang.String", "[Ljava.lang.Class;")
        .orShould()
        .callMethod("java.lang.Class", "getField", "java.lang.String")
        .orShould()
        .callMethod("java.lang.Class", "getConstructor", "[Ljava.lang.Class;")
        .orShould()
        .callMethod("java.lang.reflect.AccessibleObject", "setAccessible", "boolean")
        .allowEmptyShould(true);
  }

  private static ArchRule noInternalFrameworkLeaks() {
    return noClasses()
        .should()
        .dependOnClassesThat()
        .resideInAnyPackage("io.helidon..", "io.avaje..", "io.kestrel.helidon..")
        .allowEmptyShould(true);
  }

  private static ArchRule noStdoutOrStderr() {
    return noClasses()
        .should()
        .accessField("java.lang.System", "out")
        .orShould()
        .accessField("java.lang.System", "err")
        .allowEmptyShould(true);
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

  private static DescribedPredicate<JavaClass> disallowedReflectType() {
    return new DescribedPredicate<>("java.lang.reflect type other than Type or Type[]") {
      @Override
      public boolean test(JavaClass target) {
        if (!target.getPackageName().startsWith("java.lang.reflect")) {
          return false;
        }
        String name = target.getName();
        return !"java.lang.reflect.Type".equals(name) && !"[Ljava.lang.reflect.Type;".equals(name);
      }
    };
  }
}
