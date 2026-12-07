package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class NamedQualifierTest {

  @Test
  void wiresNamedBeansSingletonsAndUnqualifiedDefaultUnambiguously() throws IOException {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;

            @Kestrel
            public class App {}
            """);

    JavaFileObject factory =
        JavaFileObjects.forSourceString(
            "com.example.StoreFactory",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Named;

            @Factory
            public class StoreFactory {
              public record DataSource(String name) {}

              @Bean
              public DataSource defaultSource() {
                return new DataSource("default");
              }

              @Bean
              @Named("analytics")
              public DataSource analyticsSource() {
                return new DataSource("analytics");
              }
            }
            """);

    JavaFileObject singletons =
        JavaFileObjects.forSourceString(
            "com.example.Senders",
            """
            package com.example;

            import io.kestrel.aot.annotations.Named;
            import io.kestrel.aot.annotations.Singleton;

            public class Senders {
              public interface Sender {
                String id();
              }

              @Singleton
              @Named("email")
              public static class EmailSender implements Sender {
                @Override public String id() { return "email"; }
              }

              @Singleton
              @Named("sms")
              public static class SmsSender implements Sender {
                @Override public String id() { return "sms"; }
              }
            }
            """);

    JavaFileObject routes =
        JavaFileObjects.forSourceString(
            "com.example.DemoRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Named;
            import io.kestrel.aot.annotations.Path;

            @Path("/demo")
            public class DemoRoutes {
              private final StoreFactory.DataSource primary;
              private final StoreFactory.DataSource analytics;
              private final Senders.Sender sender;

              public DemoRoutes(
                  StoreFactory.DataSource primary,
                  @Named("analytics") StoreFactory.DataSource analytics,
                  @Named("sms") Senders.Sender sender) {
                this.primary = primary;
                this.analytics = analytics;
                this.sender = sender;
              }

              @Get
              public String check() {
                return primary.name() + ":" + analytics.name() + ":" + sender.id();
              }
            }
            """);

    Compilation compilation =
        javac().withProcessors(new KestrelAotProcessor()).compile(app, factory, singletons, routes);
    assertThat(compilation).succeeded();

    JavaFileObject generated =
        compilation
            .generatedFile(StandardLocation.SOURCE_OUTPUT, "com.example", "App_AotApplication.java")
            .orElseThrow();
    String source = generated.getCharContent(false).toString();
    assertThat(source)
        .contains("defaultSource()")
        .contains("analyticsSource()")
        .contains("new DemoRoutes(");
  }

  @Test
  void rejectsMissingBlankAndAmbiguousNamedQualifiers() {
    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        @Kestrel
        public class App {
          @Factory
          public static class DbFactory {
            @Bean @Named("primary") public String primary() { return "p"; }
          }
          @Path("/x")
          public static class Routes {
            public Routes(@Named("missing") String db) {}
            @Get public String ok() { return "ok"; }
          }
        }
        """,
        "with @Named(\"missing\")");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        @Kestrel
        public class App {
          @Factory
          public static class DbFactory {
            @Bean @Named("  ") public String blank() { return "p"; }
          }
        }
        """,
        "@Named qualifier must not be blank");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        @Kestrel
        public class App {
          @Factory
          public static class DbFactory {
            @Bean @Named("a") public String one() { return "1"; }
            @Bean @Named("b") public String two() { return "2"; }
          }
          @Path("/x")
          public static class Routes {
            public Routes(String ambiguous) {}
            @Get public String ok() { return "ok"; }
          }
        }
        """,
        "Ambiguous bean candidates");

    assertFailsWith(
        """
        package com.example;
        import io.kestrel.aot.annotations.*;
        @Kestrel
        public class App {
          @Factory
          public static class DbFactory {
            @Bean @Named("dup") public String one() { return "1"; }
            @Bean @Named("dup") public String two() { return "2"; }
          }
          @Path("/x")
          public static class Routes {
            public Routes(@Named("dup") String val) {}
            @Get public String ok() { return "ok"; }
          }
        }
        """,
        "Ambiguous bean candidates");
  }

  private static void assertFailsWith(String source, String expectedError) {
    JavaFileObject file = JavaFileObjects.forSourceString("com.example.App", source);
    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(file);
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining(expectedError);
  }
}
