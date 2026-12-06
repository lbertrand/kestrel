package io.kestrel.arch;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.Properties;
import java.util.Stack;
import java.util.Vector;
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
        .resideInAPackage("io.kestrel..")
        .and()
        .areDeclaredInClassesThat()
        .resideOutsideOfPackages(
            "io.kestrel.aot..", "io.kestrel.example..", "io.kestrel.perf..", "io.kestrel.testing..")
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

  @Test
  void frameworkRuntimeModulesMustNotHoldLegacyMutableOrSynchronizedFields() {
    noFields()
        .that()
        .areDeclaredInClassesThat()
        .resideInAPackage("io.kestrel..")
        .and()
        .areDeclaredInClassesThat()
        .resideOutsideOfPackages("io.kestrel.aot..", "io.kestrel.example..", "io.kestrel.testing..")
        .should()
        .haveRawType(Hashtable.class)
        .orShould()
        .haveRawType(Vector.class)
        .orShould()
        .haveRawType(Stack.class)
        .orShould()
        .haveRawType(Properties.class)
        .orShould()
        .haveRawType(Date.class)
        .orShould()
        .haveRawType(Calendar.class)
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void frameworkRuntimeModulesMustUseSystemLoggerInsteadOfStdoutOrStderr() {
    noClasses()
        .that()
        .resideInAPackage("io.kestrel..")
        .and()
        .resideOutsideOfPackages(
            "io.kestrel.example..",
            "io.kestrel.perf..",
            "io.kestrel.testing..",
            "io.kestrel.aot.testing..")
        .should()
        .accessField(System.class, "out")
        .orShould()
        .accessField(System.class, "err")
        .check(PRODUCTION_CLASSES);
  }

  @Test
  void publicImmutableValueAndConfigTypesMustBeFinalWithFinalFields() {
    com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes()
        .that()
        .haveFullyQualifiedName("io.kestrel.Response")
        .or()
        .haveFullyQualifiedName("io.kestrel.PageRequest")
        .or()
        .haveFullyQualifiedName("io.kestrel.Page")
        .or()
        .haveFullyQualifiedName("io.kestrel.CursorPage")
        .or()
        .haveFullyQualifiedName("io.kestrel.ProblemDetail")
        .or()
        .haveFullyQualifiedName("io.kestrel.TraceContext")
        .or()
        .haveFullyQualifiedName("io.kestrel.http.SseEvent")
        .or()
        .haveFullyQualifiedName("io.kestrel.http.MultipartPart")
        .or()
        .haveFullyQualifiedName("io.kestrel.http.MultipartForm")
        .or()
        .haveFullyQualifiedName("io.kestrel.concurrency.Bulkhead")
        .or()
        .haveFullyQualifiedName("io.kestrel.cache.Cache")
        .or()
        .haveFullyQualifiedName("io.kestrel.cache.CacheStats")
        .or()
        .haveFullyQualifiedName("io.kestrel.logging.JsonLogFormatter")
        .or()
        .haveFullyQualifiedName("io.kestrel.logging.AccessLogFilter")
        .or()
        .haveFullyQualifiedName("io.kestrel.security.Principal")
        .or()
        .haveFullyQualifiedName("io.kestrel.cors.Cors")
        .or()
        .haveFullyQualifiedName("io.kestrel.jdbc.DatabaseConfig")
        .or()
        .haveFullyQualifiedName("io.kestrel.jdbc.DatabaseMigrations")
        .or()
        .haveFullyQualifiedName("io.kestrel.jdbc.Migration")
        .or()
        .haveFullyQualifiedName("io.kestrel.jdbc.MigrationResult")
        .or()
        .haveFullyQualifiedName("io.kestrel.httpclient.HttpClientConfig")
        .or()
        .haveFullyQualifiedName("io.kestrel.httpclient.RetryPolicy")
        .or()
        .haveFullyQualifiedName("io.kestrel.httpclient.CircuitBreaker")
        .or()
        .haveFullyQualifiedName("io.kestrel.idempotency.IdempotencyRecord")
        .or()
        .haveFullyQualifiedName("io.kestrel.idempotency.InMemoryIdempotencyStore")
        .or()
        .haveFullyQualifiedName("io.kestrel.idempotency.JdbcIdempotencyStore")
        .or()
        .haveFullyQualifiedName("io.kestrel.idempotency.IdempotencyFilter")
        .or()
        .haveFullyQualifiedName("io.kestrel.observability.Observability")
        .or()
        .haveFullyQualifiedName("io.kestrel.openapi.OpenApi")
        .or()
        .haveFullyQualifiedName("io.kestrel.openapi.OpenApiDocument")
        .or()
        .haveFullyQualifiedName("io.kestrel.ratelimit.RateLimiter")
        .or()
        .haveFullyQualifiedName("io.kestrel.ratelimit.RateLimitDecision")
        .or()
        .haveFullyQualifiedName("io.kestrel.scheduling.CronExpression")
        .or()
        .haveFullyQualifiedName("io.kestrel.staticfiles.StaticFiles")
        .or()
        .haveFullyQualifiedName("io.kestrel.messaging.Message")
        .or()
        .haveFullyQualifiedName("io.kestrel.messaging.MessagingConfig")
        .or()
        .haveFullyQualifiedName("io.kestrel.messaging.MessagingHealthCheck")
        .or()
        .haveFullyQualifiedName("io.kestrel.websocket.WebSocketCloseReason")
        .or()
        .haveFullyQualifiedName("io.kestrel.websocket.WebSocketHandshake")
        .or()
        .haveFullyQualifiedName("io.kestrel.websocket.WebSocketRooms")
        .or()
        .haveFullyQualifiedName("io.kestrel.websocket.WebSockets")
        .or()
        .haveFullyQualifiedName("io.kestrel.http.CacheControl")
        .or()
        .haveFullyQualifiedName("io.kestrel.http.Etag")
        .or()
        .haveFullyQualifiedName("io.kestrel.http.CompressionFilter")
        .or()
        .haveFullyQualifiedName("io.kestrel.http.ConditionalGetFilter")
        .or()
        .haveFullyQualifiedName("io.kestrel.locks.LockLease")
        .or()
        .haveFullyQualifiedName("io.kestrel.locks.InMemoryLockManager")
        .or()
        .haveFullyQualifiedName("io.kestrel.locks.JdbcLockManager")
        .or()
        .haveFullyQualifiedName("io.kestrel.locks.LockHealthCheck")
        .or()
        .haveFullyQualifiedName("io.kestrel.outbox.Outbox")
        .or()
        .haveFullyQualifiedName("io.kestrel.outbox.OutboxEvent")
        .or()
        .haveFullyQualifiedName("io.kestrel.outbox.OutboxStats")
        .or()
        .haveFullyQualifiedName("io.kestrel.outbox.OutboxHealthCheck")
        .or()
        .haveFullyQualifiedName("io.kestrel.outbox.OutboxRelay")
        .or()
        .haveFullyQualifiedName("io.kestrel.messaging.InMemoryMessageBus")
        .or()
        .haveFullyQualifiedName("io.kestrel.messaging.KafkaMessageConsumer")
        .or()
        .haveFullyQualifiedName("io.kestrel.messaging.KafkaMessagePublisher")
        .or()
        .haveFullyQualifiedName("io.kestrel.messaging.OutboxMessageBridge")
        .or()
        .haveFullyQualifiedName("io.kestrel.cache.CacheHealthCheck")
        .or()
        .haveFullyQualifiedName("io.kestrel.jdbc.DatabaseHealthCheck")
        .or()
        .haveFullyQualifiedName("io.kestrel.scheduling.SchedulerHealthCheck")
        .should()
        .haveModifier(JavaModifier.FINAL)
        .andShould()
        .haveOnlyFinalFields()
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
