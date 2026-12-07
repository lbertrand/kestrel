package io.kestrel.aot.features.scheduling;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class ScheduledAotExtensionTest {

  @Test
  void compilesSingletonAndKestrelScheduledMethodsIntoDirectSchedulerWiring() throws IOException {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.scheduling.Scheduled;

            @Kestrel
            public class App {
              @Scheduled(every = "PT10S", initialDelay = "PT2S")
              public void heartbeat() {}
            }
            """);

    JavaFileObject jobs =
        JavaFileObjects.forSourceString(
            "com.example.MaintenanceJobs",
            """
            package com.example;

            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.scheduling.Scheduled;

            @Singleton
            public class MaintenanceJobs {
              @Scheduled(fixedDelay = "PT30S")
              void drainOutbox() {}

              @Scheduled(cron = "0 2 * * *", zone = "Europe/Paris", name = "nightly-cleanup")
              void cleanup() {}
            }
            """);

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(app, jobs);
    assertThat(compilation).succeeded();

    JavaFileObject generated =
        compilation
            .generatedFile(StandardLocation.SOURCE_OUTPUT, "com.example", "App_AotApplication.java")
            .orElseThrow();
    String source = generated.getCharContent(false).toString();
    assertThat(source)
        .contains("Scheduler.builder()")
        .contains(".task(\"App.heartbeat\"")
        .contains(".every(Duration.ofSeconds(10L))")
        .contains(".initialDelay(Duration.ofSeconds(2L))")
        .contains(".task(\"MaintenanceJobs.drainOutbox\"")
        .contains(".fixedDelay(Duration.ofSeconds(30L))")
        .contains(".task(\"nightly-cleanup\"")
        .contains(".cron(\"0 2 * * *\", ZoneId.of(\"Europe/Paris\"))")
        .contains(".overlap(OverlapPolicy.SKIP_IF_RUNNING)")
        .contains("builder.addComponent(")
        .doesNotContain("java.lang.reflect")
        .doesNotContain("ServiceLoader");

    ScheduledAotExtension empty = new ScheduledAotExtension();
    assertThat(empty.requiredBeans()).isEmpty();
    assertThat(empty.contributeToApplication("builder")).isEmpty();
  }

  @Test
  void rejectsMissingOrMultipleTriggers() {
    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled
          void none() {}
        }
        """,
        "exactly one of every, fixedDelay, or cron");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(every = "PT5S", cron = "* * * * *")
          void both() {}
        }
        """,
        "exactly one of every, fixedDelay, or cron");
  }

  @Test
  void rejectsInvalidDurationsCronAndZone() {
    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(every = "5m")
          void badDuration() {}
        }
        """,
        "not a valid ISO-8601 duration");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(fixedDelay = "PT0S")
          void zeroFixedDelay() {}
        }
        """,
        "must be positive");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(every = "PT0S")
          void zeroDuration() {}
        }
        """,
        "must be positive");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(every = "PT5S", initialDelay = "-PT1S")
          void negDelay() {}
        }
        """,
        "must be non-negative");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(cron = "99 * * * *")
          void badCron() {}
        }
        """,
        "invalid cron expression");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(fixedDelay = "bad")
          void badFixedDelay() {}
        }
        """,
        "not a valid ISO-8601 duration");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(fixedDelay = "-PT1S")
          void negFixedDelay() {}
        }
        """,
        "must be positive");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(every = "PT5S", initialDelay = "bad")
          void badInitialDelay() {}
        }
        """,
        "not a valid ISO-8601 duration");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(cron = "0 2 * * *", zone = " ")
          void blankZone() {}
        }
        """,
        "zone must not be blank");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(cron = "0 2 * * *", zone = "Mars/Olympus")
          void badZone() {}
        }
        """,
        "invalid ZoneId");
  }

  @Test
  void rejectsIncompatibleOptionsInvalidMethodsNonBeansAndDuplicateNames() {
    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(cron = "* * * * *", initialDelay = "PT5S")
          void cronWithDelay() {}
        }
        """,
        "cron cannot be combined with initialDelay");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(fixedDelay = "PT5S", overlap = Scheduled.Overlap.ALLOW_CONCURRENT)
          void fixedConcurrent() {}
        }
        """,
        "fixedDelay cannot be combined with ALLOW_CONCURRENT");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(every = "PT5S")
          private void secret() {}
        }
        """,
        "must not be private, static, or abstract");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(every = "PT5S")
          static void staticJob() {}
        }
        """,
        "must not be private, static, or abstract");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(every = "PT5S")
          void withArg(String arg) {}
        }
        """,
        "must take zero parameters");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(every = "PT5S")
          String nonVoid() { return ""; }
        }
        """,
        "must return void");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.scheduling.Scheduled;
        public class PlainClass {
          @Scheduled(every = "PT5S")
          void orphan() {}
        }
        """,
        "annotated with @Singleton or @Kestrel");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Singleton;
        import io.kestrel.aot.scheduling.Scheduled;
        public class BadApp {
          @Singleton
          public class InnerJob {
            @Scheduled(every = "PT5S")
            void tick() {}
          }
        }
        """,
        "nested declaring class must be static");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.Kestrel;
        import io.kestrel.aot.scheduling.Scheduled;
        @Kestrel
        public class BadApp {
          @Scheduled(every = "PT5S", name = "same")
          void first() {}

          @Scheduled(every = "PT10S", name = "same")
          void second() {}
        }
        """,
        "Duplicate @Scheduled task name");
  }

  @Test
  void wrapsScheduledTasksWithDistributedLockWhenPresent() throws IOException {
    JavaFileObject busyPolicy =
        JavaFileObjects.forSourceString(
            "io.kestrel.aot.locks.BusyPolicy",
            """
            package io.kestrel.aot.locks;
            public enum BusyPolicy { SKIP, THROW }
            """);
    JavaFileObject lockAnn =
        JavaFileObjects.forSourceString(
            "io.kestrel.aot.locks.DistributedLock",
            """
            package io.kestrel.aot.locks;
            public @interface DistributedLock {
              String name();
              String lease() default "PT30S";
              String waitTimeout() default "PT0S";
              BusyPolicy onBusy() default BusyPolicy.SKIP;
            }
            """);
    JavaFileObject lockMgr =
        JavaFileObjects.forSourceString(
            "io.kestrel.locks.LockManager",
            """
            package io.kestrel.locks;
            import java.time.Duration;
            public interface LockManager {
              void withLockVoid(String name, Duration lease, Duration wait, Runnable r);
              boolean tryWithLockVoid(String name, Duration lease, Runnable r);
            }
            """);
    JavaFileObject inMemMgr =
        JavaFileObjects.forSourceString(
            "io.kestrel.locks.InMemoryLockManager",
            """
            package io.kestrel.locks;
            import java.time.Duration;
            public final class InMemoryLockManager implements LockManager {
              public static InMemoryLockManager create() { return new InMemoryLockManager(); }
              public void withLockVoid(String n, Duration l, Duration w, Runnable r) { r.run(); }
              public boolean tryWithLockVoid(String n, Duration l, Runnable r) { r.run(); return true; }
            }
            """);
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.locks.BusyPolicy;
            import io.kestrel.aot.locks.DistributedLock;
            import io.kestrel.aot.scheduling.Scheduled;

            @Kestrel
            public class App {
              @Deprecated
              @Scheduled(every = "PT5S", name = "skip-job")
              @DistributedLock(name = "skip-lock", lease = "PT4S")
              public void skipJob() {}

              @Scheduled(every = "PT10S", name = "throw-job")
              @DistributedLock(
                  name = "throw-lock",
                  lease = "PT8S",
                  waitTimeout = "PT1S",
                  onBusy = BusyPolicy.THROW)
              public void throwJob() {}

              @Scheduled(every = "PT15S", name = "blank-lock-job")
              @DistributedLock(name = " ")
              public void blankLockJob() {}
            }
            """);

    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(busyPolicy, lockAnn, lockMgr, inMemMgr, app);
    assertThat(compilation).succeeded();
    String generated =
        compilation
            .generatedFile(StandardLocation.SOURCE_OUTPUT, "com.example", "App_AotApplication.java")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(generated).contains("var kestrelLockManager = InMemoryLockManager.create();");
    assertThat(generated).contains("tryWithLockVoid(\"skip-lock\"");
    assertThat(generated).contains("withLockVoid(\"throw-lock\"");
    assertThat(generated).contains(".run(bean0::blankLockJob)");

    JavaFileObject customApp =
        JavaFileObjects.forSourceString(
            "com.example.CustomApp",
            """
            package com.example;
            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.locks.DistributedLock;
            import io.kestrel.aot.scheduling.Scheduled;
            import io.kestrel.locks.InMemoryLockManager;
            import io.kestrel.locks.LockManager;

            @Kestrel
            @Factory
            public class CustomApp {
              @Bean
              public LockManager lockManager() {
                return InMemoryLockManager.create();
              }

              @Scheduled(every = "PT5S", name = "custom-job")
              @DistributedLock(name = "custom-lock")
              public void customJob() {}
            }
            """);
    assertThat(
            javac()
                .withProcessors(new KestrelAotProcessor())
                .compile(busyPolicy, lockAnn, lockMgr, inMemMgr, customApp))
        .succeeded();

    JavaFileObject badLockApp =
        JavaFileObjects.forSourceString(
            "com.example.BadLockDurationApp",
            """
            package com.example;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.scheduling.Scheduled;
            import io.kestrel.aot.locks.DistributedLock;

            @Kestrel
            public class BadLockDurationApp {
              @Scheduled(every = "PT5S", name = "bad-lock-job")
              @DistributedLock(name = "bad-lock", lease = "not-a-duration")
              public void run() {}
            }
            """);
    Compilation badLockComp =
        javac().withProcessors(new KestrelAotProcessor()).compile(lockAnn, badLockApp);
    assertThat(badLockComp).failed();
    assertThat(badLockComp).hadErrorContaining("@DistributedLock lease");
  }

  private static void assertFailsWith(String source, String expectedError) {
    String className =
        source.contains("class PlainClass") ? "com.example.PlainClass" : "com.example.BadApp";
    JavaFileObject file = JavaFileObjects.forSourceString(className, source);
    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(file);
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining(expectedError);
  }
}
