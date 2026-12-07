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

class BulkheadRouteAotTest {

  @Test
  void generatesClassAndMethodBulkheadsInRouteProvider() throws IOException {
    JavaFileObject controller =
        JavaFileObjects.forSourceString(
            "com.example.ReportRoutes",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bulkhead;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;

            @Path("/reports")
            @Bulkhead(maxConcurrent = 8, name = "reports-all")
            public class ReportRoutes {

              @Get("/summary")
              public String summary() {
                return "ok";
              }

              @Get("/heavy")
              @Bulkhead(maxConcurrent = 2, maxWait = "PT0.1S")
              public String heavy() {
                return "heavy";
              }
            }
            """);

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(controller);
    assertThat(compilation).succeeded();

    JavaFileObject provider =
        compilation
            .generatedFile(
                StandardLocation.SOURCE_OUTPUT, "com.example", "ReportRoutes_RouteProvider.java")
            .orElseThrow();
    String src = provider.getCharContent(false).toString();
    assertThat(src).contains("Bulkhead.of(\"reports-all\", 8)");
    assertThat(src).contains("Bulkhead.of(\"ReportRoutes.heavy\", 2, Duration.ofNanos(");
    assertThat(src).contains("this.controllerBulkhead.executeVoid(() ->");
    assertThat(src).contains("this.bulkhead_0.executeVoid(() ->");
  }

  @Test
  void rejectsInvalidBulkheadAttributes() {
    JavaFileObject badConcurrency =
        JavaFileObjects.forSourceString(
            "com.example.BadConcurrency",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bulkhead;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;

            @Path("/bad")
            public class BadConcurrency {
              @Get
              @Bulkhead(maxConcurrent = 0)
              public String ping() {
                return "pong";
              }
            }
            """);
    Compilation c1 = javac().withProcessors(new KestrelAotProcessor()).compile(badConcurrency);
    assertThat(c1).failed();
    assertThat(c1).hadErrorContaining("@Bulkhead maxConcurrent must be >= 1");

    JavaFileObject badWait =
        JavaFileObjects.forSourceString(
            "com.example.BadWait",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bulkhead;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;

            @Path("/bad2")
            @Bulkhead(maxConcurrent = 2, maxWait = "PT-1S")
            public class BadWait {
              @Get
              public String ping() {
                return "pong";
              }
            }
            """);
    Compilation c2 = javac().withProcessors(new KestrelAotProcessor()).compile(badWait);
    assertThat(c2).failed();
    assertThat(c2).hadErrorContaining("@Bulkhead maxWait must not be negative");
  }
}
