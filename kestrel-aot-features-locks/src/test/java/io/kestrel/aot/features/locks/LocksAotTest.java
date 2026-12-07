package io.kestrel.aot.features.locks;

import static com.google.testing.compile.CompilationSubject.assertThat;

import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class LocksAotTest {

  @Test
  void generatesLockedDelegateForSingletonAndScheduledLockWrapperWithDefaultManager() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class App {}
            """);

    JavaFileObject singletonService =
        JavaFileObjects.forSourceString(
            "com.example.BillingService",
            """
            package com.example;

            import java.util.Optional;
            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.locks.BusyPolicy;
            import io.kestrel.aot.locks.DistributedLock;

            @Singleton
            public class BillingService {

              @DistributedLock(name = "invoice-void", lease = "PT10S")
              public void runVoid(String id) {}

              @DistributedLock(name = "invoice-opt", lease = "PT15S", onBusy = BusyPolicy.SKIP)
              public Optional<String> tryCompute(String id) {
                return Optional.of(id);
              }

              @DistributedLock(
                  name = "invoice-strict",
                  lease = "PT20S",
                  waitTimeout = "PT2S",
                  onBusy = BusyPolicy.THROW)
              public String computeStrict(String id) {
                return id;
              }

              @DistributedLock(
                  name = "invoice-throw-void",
                  lease = "PT5S",
                  waitTimeout = "PT1S",
                  onBusy = BusyPolicy.THROW)
              public void runStrictVoid() {}
            }
            """);

    JavaFileObject scheduledJobs =
        JavaFileObjects.forSourceString(
            "com.example.CleanupJobs",
            """
            package com.example;

            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.locks.BusyPolicy;
            import io.kestrel.aot.locks.DistributedLock;
            import io.kestrel.aot.scheduling.Scheduled;

            @Singleton
            public class CleanupJobs {

              @Scheduled(every = "PT5S", name = "cleanup-skip")
              @DistributedLock(name = "cleanup-lock", lease = "PT4S")
              public void cleanupSkip() {}

              @Scheduled(every = "PT10S", name = "cleanup-throw")
              @DistributedLock(
                  name = "cleanup-strict",
                  lease = "PT8S",
                  waitTimeout = "PT1S",
                  onBusy = BusyPolicy.THROW)
              public void cleanupThrow() {}
            }
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(app, singletonService, scheduledJobs);
    assertThat(compilation).succeeded();

    var lockedSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.BillingService_Locked")
            .contentsAsUtf8String();
    lockedSource.contains("lockManager.tryWithLockVoid(\"invoice-void\"");
    lockedSource.contains("lockManager.tryWithLock(\"invoice-opt\"");
    lockedSource.contains("lockManager.withLock(\"invoice-strict\"");
    lockedSource.contains("lockManager.withLockVoid(\"invoice-throw-void\"");

    var appSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.App_AotApplication")
            .contentsAsUtf8String();
    appSource.contains("var kestrelLockManager = InMemoryLockManager.create();");
    appSource.contains("kestrelLockManager.tryWithLockVoid(\"cleanup-lock\"");
    appSource.contains("kestrelLockManager.withLockVoid(\"cleanup-strict\"");
  }

  @Test
  void wiresCustomLockManagerBeanIntoScheduledTask() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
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
            public class App {

              @Bean
              public LockManager lockManager() {
                return InMemoryLockManager.create();
              }

              @Scheduled(every = "PT5S", name = "leader-task")
              @DistributedLock(name = "leader")
              public void tick() {}
            }
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app);
    assertThat(compilation).succeeded();
    var appSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.App_AotApplication")
            .contentsAsUtf8String();
    appSource.doesNotContain("var kestrelLockManager");
    appSource.contains(".tryWithLockVoid(\"leader\"");
  }

  @Test
  void rejectsInvalidDistributedLockDeclarations() {
    JavaFileObject nonSingleton =
        JavaFileObjects.forSourceString(
            "com.example.PlainService",
            """
            package com.example;

            import io.kestrel.aot.locks.DistributedLock;

            public class PlainService {
              @DistributedLock(name = "x")
              public void work() {}
            }
            """);
    Compilation nonSingComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(nonSingleton);
    assertThat(nonSingComp).failed();
    assertThat(nonSingComp).hadErrorContaining("inside a @Singleton bean");

    JavaFileObject badMethods =
        JavaFileObjects.forSourceString(
            "com.example.BadLockMethods",
            """
            package com.example;

            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.locks.BusyPolicy;
            import io.kestrel.aot.locks.DistributedLock;

            @Singleton
            public class BadLockMethods {

              @DistributedLock(name = "p")
              private void priv() {}

              @DistributedLock(name = "s")
              public static void stat() {}

              @DistributedLock(name = " ", lease = "PT0S", waitTimeout = "-PT1S")
              public String badAttrs() {
                return "x";
              }

              @DistributedLock(name = "bad-dur", lease = "not-a-dur", waitTimeout = "bad", onBusy = BusyPolicy.THROW)
              public void badDurs() {}

              @DistributedLock(name = "empty-durs", lease = "", waitTimeout = "")
              public int badPrimitive() {
                return 1;
              }

              @DistributedLock(
                  name = "skip-with-wait",
                  lease = "PT5S",
                  waitTimeout = "PT2S",
                  onBusy = BusyPolicy.SKIP)
              public void skipWithNonZeroWait() {}
            }
            """);
    Compilation badComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(badMethods);
    assertThat(badComp).failed();
    assertThat(badComp).hadErrorContaining("must not be private or static");
    assertThat(badComp).hadErrorContaining("name must not be blank");
    assertThat(badComp).hadErrorContaining("positive ISO-8601 duration");
    assertThat(badComp).hadErrorContaining("non-negative ISO-8601 duration");
    assertThat(badComp).hadErrorContaining("requires a void or Optional return type");
    assertThat(badComp).hadErrorContaining("waitTimeout must be zero (PT0S)");
  }

  @Test
  void qualifiesDelegateAndLockManagerAgainstParameterCollisions() {
    JavaFileObject bean =
        JavaFileObjects.forSourceString(
            "com.example.CollidingJob",
            """
            package com.example;

            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.locks.BusyPolicy;
            import io.kestrel.aot.locks.DistributedLock;

            @Singleton
            public class CollidingJob {
              @DistributedLock(name = "job", lease = "PT5S", onBusy = BusyPolicy.THROW)
              public void run(String delegate, String lockManager) {}
            }
            """);
    Compilation comp = Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(bean);
    assertThat(comp).succeeded();
    assertThat(comp)
        .generatedSourceFile("com.example.CollidingJob_Locked")
        .contentsAsUtf8String()
        .contains("this.lockManager.withLockVoid(\"job\"");
    assertThat(comp)
        .generatedSourceFile("com.example.CollidingJob_Locked")
        .contentsAsUtf8String()
        .contains("this.delegate.run(delegate, lockManager)");
  }
}
