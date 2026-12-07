package io.kestrel.aot.features.outbox;

import static com.google.testing.compile.CompilationSubject.assertThat;

import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class OutboxAotTest {

  private static JavaFileObject dbFactory() {
    return JavaFileObjects.forSourceString(
        "com.example.DbFactory",
        """
        package com.example;

        import io.kestrel.aot.annotations.Bean;
        import io.kestrel.aot.annotations.Factory;
        import io.kestrel.jdbc.Database;
        import io.kestrel.jdbc.DatabaseConfig;

        @Factory
        public class DbFactory {

          @Bean
          public Database database() {
            return Database.create(
                DatabaseConfig.builder("jdbc:h2:mem:outbox_aot;DB_CLOSE_DELAY=-1")
                    .username("sa")
                    .password("")
                    .build());
          }
        }
        """);
  }

  @Test
  void generatesOutboxFactoryDispatcherSwitchAndRelayWiring() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.outbox.OutboxRelay;

            @Kestrel
            @OutboxRelay(pollInterval = "PT2S", batchSize = 25, maxAttempts = 5, tableName = "app_outbox")
            public class App {}
            """);

    JavaFileObject dto =
        JavaFileObjects.forSourceString(
            "com.example.OrderCreated",
            """
            package com.example;

            import io.kestrel.json.Json;

            @Json
            public record OrderCreated(String orderId) {}
            """);

    JavaFileObject handler =
        JavaFileObjects.forSourceString(
            "com.example.OrderEventHandlers",
            """
            package com.example;

            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.outbox.OutboxHandler;
            import io.kestrel.outbox.OutboxEvent;

            @Singleton
            public class OrderEventHandlers {

              @OutboxHandler(eventType = "order.created")
              public void onOrderCreated(OrderCreated payload) {}

              @OutboxHandler(eventType = "order.audit")
              public void onAudit(OutboxEvent event) {}
            }
            """);

    JavaFileObject routes =
        JavaFileObjects.forSourceString(
            "com.example.OrderRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.annotations.Text;
            import io.kestrel.outbox.Outbox;

            @Path("/orders")
            public final class OrderRoutes {
              private final Outbox outbox;

              public OrderRoutes(Outbox outbox) {
                this.outbox = outbox;
              }

              @Post
              @Text
              public String create() {
                return outbox.tableName();
              }
            }
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(app, dbFactory(), dto, handler, routes);
    assertThat(compilation).succeeded();

    var factorySource =
        assertThat(compilation)
            .generatedSourceFile("com.example.App_OutboxFactory")
            .contentsAsUtf8String();
    factorySource.contains("public Outbox outbox(Database database)");
    factorySource.contains("Outbox.builder(database).tableName(\"app_outbox\").build()");

    var appSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.App_AotApplication")
            .contentsAsUtf8String();
    appSource.contains("JsonCodec.of(OrderCreated.class)");
    appSource.contains("switch (event.eventType())");
    appSource.contains("case \"order.audit\"");
    appSource.contains("case \"order.created\"");
    appSource.contains(".tableName(\"app_outbox\")");
    appSource.contains(".pollInterval(Duration.ofSeconds(2L))");
    appSource.contains(".batchSize(25)");
    appSource.contains(".maxAttempts(5)");
  }

  @Test
  void supportsOutboxHandlerWithDefaultRelaySettingsWhenOutboxRelayOmitted() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class App {}
            """);

    JavaFileObject handler =
        JavaFileObjects.forSourceString(
            "com.example.SimpleHandler",
            """
            package com.example;

            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.outbox.OutboxHandler;
            import io.kestrel.outbox.OutboxEvent;

            @Singleton
            public class SimpleHandler {

              @OutboxHandler(eventType = "ping")
              public void onPing(OutboxEvent event) {}
            }
            """);

    Compilation compilation =
        Compiler.javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(app, dbFactory(), handler);
    assertThat(compilation).succeeded();

    var appSource =
        assertThat(compilation)
            .generatedSourceFile("com.example.App_AotApplication")
            .contentsAsUtf8String();
    appSource.contains(".tableName(\"kestrel_outbox\")");
    appSource.contains(".pollInterval(Duration.ofSeconds(1L))");
  }

  @Test
  void failsWhenDatabaseBeanMissing() {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.outbox.OutboxRelay;

            @Kestrel
            @OutboxRelay
            public class App {}
            """);

    Compilation compilation =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(app);
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining("io.kestrel.jdbc.Database");

    JavaFileObject appHandlerOnly =
        JavaFileObjects.forSourceString(
            "com.example.AppHandlerOnly",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class AppHandlerOnly {}
            """);
    JavaFileObject handler =
        JavaFileObjects.forSourceString(
            "com.example.OnlyHandler",
            """
            package com.example;

            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.outbox.OutboxHandler;
            import io.kestrel.outbox.OutboxEvent;

            @Singleton
            public class OnlyHandler {
              @OutboxHandler(eventType = "x")
              public void handle(OutboxEvent e) {}
            }
            """);
    Compilation handlerOnlyComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(appHandlerOnly, handler);
    assertThat(handlerOnlyComp).failed();
    assertThat(handlerOnlyComp).hadErrorContaining("requires a Database @Bean");
  }

  @Test
  void rejectsInvalidRelayAndHandlerDeclarations() {
    JavaFileObject badRelay =
        JavaFileObjects.forSourceString(
            "com.example.BadRelay",
            """
            package com.example;

            import io.kestrel.aot.outbox.OutboxRelay;

            @OutboxRelay(pollInterval = "bad", batchSize = 0, maxAttempts = 0, tableName = "bad-table!")
            public class BadRelay {}
            """);
    Compilation badRelayComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(badRelay);
    assertThat(badRelayComp).failed();
    assertThat(badRelayComp).hadErrorContaining("must be declared on a @Kestrel or @Factory");

    JavaFileObject badRelayAttrs =
        JavaFileObjects.forSourceString(
            "com.example.BadRelayAttrs",
            """
            package com.example;

            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.outbox.OutboxRelay;

            @Factory
            @OutboxRelay(pollInterval = "PT0S", batchSize = 0, maxAttempts = 0, tableName = "bad-name")
            public class BadRelayAttrs {}
            """);
    Compilation badAttrsComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(badRelayAttrs);
    assertThat(badAttrsComp).failed();
    assertThat(badAttrsComp).hadErrorContaining("positive ISO-8601 duration");
    assertThat(badAttrsComp).hadErrorContaining("batchSize must be > 0");
    assertThat(badAttrsComp).hadErrorContaining("maxAttempts must be > 0");
    assertThat(badAttrsComp).hadErrorContaining("tableName must match");

    JavaFileObject nonSingleton =
        JavaFileObjects.forSourceString(
            "com.example.NonSingletonHandler",
            """
            package com.example;

            import io.kestrel.aot.outbox.OutboxHandler;
            import io.kestrel.outbox.OutboxEvent;

            public class NonSingletonHandler {
              @OutboxHandler(eventType = "x")
              public void handle(OutboxEvent e) {}
            }
            """);
    Compilation nonSingComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(nonSingleton);
    assertThat(nonSingComp).failed();
    assertThat(nonSingComp).hadErrorContaining("inside a @Singleton bean");

    JavaFileObject badHandlers =
        JavaFileObjects.forSourceString(
            "com.example.BadHandlers",
            """
            package com.example;

            import io.kestrel.aot.annotations.Singleton;
            import io.kestrel.aot.outbox.OutboxHandler;
            import io.kestrel.outbox.OutboxEvent;

            @Singleton
            public class BadHandlers {

              @OutboxHandler(eventType = "priv")
              private void priv(OutboxEvent e) {}

              @OutboxHandler(eventType = "stat")
              public static void stat(OutboxEvent e) {}

              @OutboxHandler(eventType = " ")
              public void blank(OutboxEvent e) {}

              @OutboxHandler(eventType = "dup")
              public void dup1(OutboxEvent e) {}

              @OutboxHandler(eventType = "dup")
              public void dup2(OutboxEvent e) {}

              @OutboxHandler(eventType = "zero")
              public void zero() {}

              @OutboxHandler(eventType = "nonjson")
              public void nonJson(String s) {}
            }
            """);
    Compilation badHandlersComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(badHandlers);
    assertThat(badHandlersComp).failed();
    assertThat(badHandlersComp).hadErrorContaining("must not be private or static");
    assertThat(badHandlersComp).hadErrorContaining("eventType must not be blank");
    assertThat(badHandlersComp).hadErrorContaining("Duplicate @OutboxHandler eventType");
    assertThat(badHandlersComp).hadErrorContaining("exactly 1 parameter");
    assertThat(badHandlersComp).hadErrorContaining("OutboxEvent or a @Json-annotated");
  }

  @Test
  void coversDuplicateRelayEmptyHandlersAndDurationValidation() {
    JavaFileObject appOnly =
        JavaFileObjects.forSourceString(
            "com.example.AppOnly",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class AppOnly {}
            """);
    assertThat(Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(appOnly))
        .succeeded();

    JavaFileObject relayNoHandlers =
        JavaFileObjects.forSourceString(
            "com.example.RelayOnlyApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.outbox.OutboxRelay;

            @Kestrel
            @OutboxRelay
            public class RelayOnlyApp {}
            """);
    assertThat(
            Compiler.javac()
                .withProcessors(new KestrelAotProcessor())
                .compile(relayNoHandlers, dbFactory()))
        .succeeded();

    JavaFileObject dup1 =
        JavaFileObjects.forSourceString(
            "com.example.RelayOne",
            """
            package com.example;

            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.outbox.OutboxRelay;

            @Factory
            @OutboxRelay
            public class RelayOne {}
            """);
    JavaFileObject dup2 =
        JavaFileObjects.forSourceString(
            "com.example.RelayTwo",
            """
            package com.example;

            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.outbox.OutboxRelay;

            @Factory
            @OutboxRelay
            public class RelayTwo {}
            """);
    Compilation dupComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(dup1, dup2);
    assertThat(dupComp).failed();
    assertThat(dupComp).hadErrorContaining("Duplicate @OutboxRelay");

    JavaFileObject emptyPoll =
        JavaFileObjects.forSourceString(
            "com.example.EmptyPollRelay",
            """
            package com.example;

            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.outbox.OutboxRelay;

            @Factory
            @OutboxRelay(pollInterval = " ", tableName = " ")
            public class EmptyPollRelay {}
            """);
    Compilation emptyComp =
        Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(emptyPoll);
    assertThat(emptyComp).failed();
    assertThat(emptyComp).hadErrorContaining("positive ISO-8601 duration");
    assertThat(emptyComp).hadErrorContaining("tableName must match");

    JavaFileObject negAndSubMs =
        JavaFileObjects.forSourceString(
            "com.example.NegPollRelay",
            """
            package com.example;

            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.outbox.OutboxRelay;

            @Factory
            @OutboxRelay(pollInterval = "-PT1S")
            public class NegPollRelay {}
            """);
    JavaFileObject subMs =
        JavaFileObjects.forSourceString(
            "com.example.SubMsPollRelay",
            """
            package com.example;

            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.outbox.OutboxRelay;

            @Factory
            @OutboxRelay(pollInterval = "PT0.0001S")
            public class SubMsPollRelay {}
            """);
    assertThat(Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(negAndSubMs))
        .failed();
    assertThat(Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(subMs)).failed();
  }
}
