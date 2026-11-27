package io.kestrel.aot.features.scheduling;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import io.kestrel.aot.KestrelAotProcessor;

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
        .contains(".every(Duration.parse(\"PT10S\"))")
        .contains(".initialDelay(Duration.parse(\"PT2S\"))")
        .contains(".task(\"MaintenanceJobs.drainOutbox\"")
        .contains(".fixedDelay(Duration.parse(\"PT30S\"))")
        .contains(".task(\"nightly-cleanup\"")
        .contains(".cron(\"0 2 * * *\", ZoneId.of(\"Europe/Paris\"))")
        .contains(".overlap(OverlapPolicy.SKIP_IF_RUNNING)")
        .contains("builder.addComponent(")
        .doesNotContain("java.lang.reflect")
        .doesNotContain("ServiceLoader");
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
        "must not be negative");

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

  private static void assertFailsWith(String source, String expectedError) {
    String className =
        source.contains("class PlainClass") ? "com.example.PlainClass" : "com.example.BadApp";
    JavaFileObject file = JavaFileObjects.forSourceString(className, source);
    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(file);
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining(expectedError);
  }
}
