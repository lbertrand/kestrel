package io.kestrel.aot.features.observability;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import javax.tools.JavaFileObject;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class ObservabilityAotExtensionTest {

  @Test
  void shouldContributeDefaultObservabilityDirectly() throws Exception {
    JavaFileObject app =
        JavaFileObjects.forSourceLines(
            "com.example.App",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.observability.Observe;",
            "@Kestrel",
            "@Observe",
            "public class App {}");

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(app);
    assertThat(compilation).succeeded();

    JavaFileObject generated =
        compilation.generatedSourceFile("com.example.App_AotApplication").orElseThrow();
    String content = generated.getCharContent(false).toString();
    assertThat(content)
        .contains("builder.feature(Observability.defaults());")
        .doesNotContain("KestrelLogging")
        .doesNotContain("AccessLogFilter");
  }

  @Test
  void shouldEmitJsonLoggingAndAccessLogWhenEnabledOnObserve() throws Exception {
    JavaFileObject bothApp =
        JavaFileObjects.forSourceLines(
            "com.example.LoggingApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.observability.Observe;",
            "@Kestrel",
            "@Observe(jsonLogging = true, accessLog = true)",
            "public class LoggingApp {}");
    Compilation c1 = javac().withProcessors(new KestrelAotProcessor()).compile(bothApp);
    assertThat(c1).succeeded();
    String bothContent =
        c1.generatedSourceFile("com.example.LoggingApp_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(bothContent)
        .contains("KestrelLogging.enableJson();")
        .contains("builder.filter(AccessLogFilter.defaults());")
        .contains("builder.feature(Observability.defaults());");

    JavaFileObject jsonOnlyApp =
        JavaFileObjects.forSourceLines(
            "com.example.JsonOnlyApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.observability.Observe;",
            "@Kestrel",
            "@Observe(jsonLogging = true)",
            "public class JsonOnlyApp {}");
    Compilation c2 = javac().withProcessors(new KestrelAotProcessor()).compile(jsonOnlyApp);
    assertThat(c2).succeeded();
    String jsonOnlyContent =
        c2.generatedSourceFile("com.example.JsonOnlyApp_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(jsonOnlyContent)
        .contains("KestrelLogging.enableJson();")
        .doesNotContain("AccessLogFilter");

    JavaFileObject accessOnlyApp =
        JavaFileObjects.forSourceLines(
            "com.example.AccessOnlyApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.observability.Observe;",
            "@Kestrel",
            "@Observe(accessLog = true)",
            "public class AccessOnlyApp {}");
    Compilation c3 = javac().withProcessors(new KestrelAotProcessor()).compile(accessOnlyApp);
    assertThat(c3).succeeded();
    String accessOnlyContent =
        c3.generatedSourceFile("com.example.AccessOnlyApp_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(accessOnlyContent)
        .doesNotContain("KestrelLogging")
        .contains("builder.filter(AccessLogFilter.defaults());");
  }

  @Test
  void shouldContributeCustomizedObserveAndSortedHealthChecks() throws Exception {
    JavaFileObject app =
        JavaFileObjects.forSourceLines(
            "com.example.CustomApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.observability.HealthCheck;",
            "import io.kestrel.aot.observability.Observe;",
            "import io.kestrel.observability.HealthResult;",
            "@Kestrel",
            "@Observe(",
            "    endpoint = \"/status\",",
            "    health = true,",
            "    healthDetails = false,",
            "    systemHealthChecks = true,",
            "    metrics = false,",
            "    tracing = false)",
            "public class CustomApp {",
            "  @HealthCheck(name = \"startup\", type = HealthCheck.Type.STARTUP)",
            "  public static class StartupCheck implements io.kestrel.observability.HealthCheck {",
            "    @Override public HealthResult check() { return HealthResult.up(); }",
            "  }",
            "  @HealthCheck(name = \"alive\", type = HealthCheck.Type.LIVENESS)",
            "  public static class AliveCheck implements io.kestrel.observability.HealthCheck {",
            "    @Override public HealthResult check() { return HealthResult.up(); }",
            "  }",
            "}");

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(app);
    assertThat(compilation).succeeded();

    JavaFileObject generated =
        compilation.generatedSourceFile("com.example.CustomApp_AotApplication").orElseThrow();
    String content = new String(generated.openInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(content)
        .contains("Observability.defaults()")
        .contains(".endpoint(\"/status\")")
        .contains(".healthDetails(false)")
        .contains(".systemHealthChecks(true)")
        .contains(".metrics(false)")
        .contains(".tracing(false)")
        .contains("var bean0 = new CustomApp.AliveCheck();")
        .contains("var bean1 = new CustomApp.StartupCheck();")
        .contains(".healthCheck(\"alive\", HealthCheckType.LIVENESS, bean0)")
        .contains(".healthCheck(\"startup\", HealthCheckType.STARTUP, bean1)");
  }

  @Test
  void shouldSynthesizeDefaultsWhenOnlyHealthCheckIsDeclared() throws Exception {
    JavaFileObject app =
        JavaFileObjects.forSourceLines(
            "com.example.HealthOnlyApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.observability.HealthCheck;",
            "import io.kestrel.observability.HealthResult;",
            "@Kestrel",
            "public class HealthOnlyApp {",
            "  @HealthCheck(name = \"ready\")",
            "  public static class ReadyCheck implements io.kestrel.observability.HealthCheck {",
            "    @Override public HealthResult check() { return HealthResult.up(); }",
            "  }",
            "}");

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(app);
    assertThat(compilation).succeeded();

    JavaFileObject generated =
        compilation.generatedSourceFile("com.example.HealthOnlyApp_AotApplication").orElseThrow();
    String content = generated.getCharContent(false).toString();
    assertThat(content)
        .contains("var bean0 = new HealthOnlyApp.ReadyCheck();")
        .contains(
            "builder.feature(Observability.defaults().healthCheck(\"ready\","
                + " HealthCheckType.READINESS, bean0));");
  }

  @Test
  void shouldWireSingletonDependencyIntoHealthCheckConstructor() throws Exception {
    JavaFileObject app =
        JavaFileObjects.forSourceLines(
            "com.example.WiredHealthApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.annotations.Singleton;",
            "import io.kestrel.aot.observability.HealthCheck;",
            "import io.kestrel.aot.observability.Observe;",
            "import io.kestrel.observability.HealthResult;",
            "@Kestrel @Observe",
            "public class WiredHealthApp {",
            "  @Singleton public static class Store { public boolean healthy() { return true; } }",
            "  @HealthCheck(name = \"store\")",
            "  public static class StoreCheck implements io.kestrel.observability.HealthCheck {",
            "    private final Store store;",
            "    public StoreCheck(Store store) { this.store = store; }",
            "    @Override public HealthResult check() {",
            "      return store.healthy() ? HealthResult.up() : HealthResult.down();",
            "    }",
            "  }",
            "}");

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(app);
    assertThat(compilation).succeeded();
    String content =
        compilation
            .generatedSourceFile("com.example.WiredHealthApp_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(content)
        .contains("var bean0 = new WiredHealthApp.Store();")
        .contains("var bean1 = new WiredHealthApp.StoreCheck(bean0);")
        .contains(".healthCheck(\"store\", HealthCheckType.READINESS, bean1)");
  }

  @Test
  void shouldRejectInvalidObserveDeclarations() {
    JavaFileObject missingKestrel =
        JavaFileObjects.forSourceLines(
            "com.example.MissingKestrel",
            "package com.example;",
            "import io.kestrel.aot.observability.Observe;",
            "@Observe",
            "public class MissingKestrel {}");
    Compilation c1 = javac().withProcessors(new KestrelAotProcessor()).compile(missingKestrel);
    assertThat(c1).failed();
    assertThat(c1)
        .hadErrorContaining("@Observe must be declared on a class annotated with @Kestrel");

    JavaFileObject duplicate1 =
        JavaFileObjects.forSourceLines(
            "com.example.AppOne",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.observability.Observe;",
            "@Kestrel @Observe public class AppOne {}");
    JavaFileObject duplicate2 =
        JavaFileObjects.forSourceLines(
            "com.example.AppTwo",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.observability.Observe;",
            "@Kestrel @Observe public class AppTwo {}");
    Compilation c2 =
        javac().withProcessors(new KestrelAotProcessor()).compile(duplicate1, duplicate2);
    assertThat(c2).failed();
    assertThat(c2).hadErrorContaining("Duplicate @Observe declaration");

    JavaFileObject badEndpoint =
        JavaFileObjects.forSourceLines(
            "com.example.BadEndpoint",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.observability.Observe;",
            "@Kestrel @Observe(endpoint = \"observe\") public class BadEndpoint {}");
    Compilation c3 = javac().withProcessors(new KestrelAotProcessor()).compile(badEndpoint);
    assertThat(c3).failed();
    assertThat(c3).hadErrorContaining("must be non-blank and start with '/'");

    JavaFileObject disabledWithCheck =
        JavaFileObjects.forSourceLines(
            "com.example.DisabledWithCheck",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.observability.HealthCheck;",
            "import io.kestrel.aot.observability.Observe;",
            "import io.kestrel.observability.HealthResult;",
            "@Kestrel @Observe(health = false)",
            "public class DisabledWithCheck {",
            "  @HealthCheck(name = \"db\")",
            "  public static class DbCheck implements io.kestrel.observability.HealthCheck {",
            "    @Override public HealthResult check() { return HealthResult.up(); }",
            "  }",
            "}");
    Compilation c4 = javac().withProcessors(new KestrelAotProcessor()).compile(disabledWithCheck);
    assertThat(c4).failed();
    assertThat(c4).hadErrorContaining("@HealthCheck cannot be used when @Observe(health = false)");
  }

  @Test
  void shouldRejectInvalidHealthCheckDeclarations() {
    JavaFileObject abstractCheck =
        JavaFileObjects.forSourceLines(
            "com.example.AbstractCheck",
            "package com.example;",
            "import io.kestrel.aot.observability.HealthCheck;",
            "@HealthCheck(name = \"abs\")",
            "public abstract class AbstractCheck implements io.kestrel.observability.HealthCheck {}");
    assertThat(javac().withProcessors(new KestrelAotProcessor()).compile(abstractCheck))
        .hadErrorContaining("concrete non-private class");

    JavaFileObject nonStaticInner =
        JavaFileObjects.forSourceLines(
            "com.example.Outer",
            "package com.example;",
            "import io.kestrel.aot.observability.HealthCheck;",
            "import io.kestrel.observability.HealthResult;",
            "public class Outer {",
            "  @HealthCheck(name = \"inner\")",
            "  public class Inner implements io.kestrel.observability.HealthCheck {",
            "    @Override public HealthResult check() { return HealthResult.up(); }",
            "  }",
            "}");
    assertThat(javac().withProcessors(new KestrelAotProcessor()).compile(nonStaticInner))
        .hadErrorContaining("must be static");

    JavaFileObject wrongContract =
        JavaFileObjects.forSourceLines(
            "com.example.WrongContract",
            "package com.example;",
            "import io.kestrel.aot.observability.HealthCheck;",
            "@HealthCheck(name = \"wrong\")",
            "public class WrongContract {}");
    assertThat(javac().withProcessors(new KestrelAotProcessor()).compile(wrongContract))
        .hadErrorContaining("must implement io.kestrel.observability.HealthCheck");

    JavaFileObject noDefaultCtor =
        JavaFileObjects.forSourceLines(
            "com.example.NoDefaultCtor",
            "package com.example;",
            "import io.kestrel.aot.observability.HealthCheck;",
            "import io.kestrel.observability.HealthResult;",
            "@HealthCheck(name = \"ctor\")",
            "public class NoDefaultCtor implements io.kestrel.observability.HealthCheck {",
            "  public NoDefaultCtor(String arg) {}",
            "  @Override public HealthResult check() { return HealthResult.up(); }",
            "}");
    assertThat(javac().withProcessors(new KestrelAotProcessor()).compile(noDefaultCtor))
        .hadErrorContaining("Unsupported constructor parameter");

    JavaFileObject blankName =
        JavaFileObjects.forSourceLines(
            "com.example.BlankName",
            "package com.example;",
            "import io.kestrel.aot.observability.HealthCheck;",
            "import io.kestrel.observability.HealthResult;",
            "@HealthCheck(name = \"   \")",
            "public class BlankName implements io.kestrel.observability.HealthCheck {",
            "  @Override public HealthResult check() { return HealthResult.up(); }",
            "}");
    assertThat(javac().withProcessors(new KestrelAotProcessor()).compile(blankName))
        .hadErrorContaining("@HealthCheck name must not be blank");

    JavaFileObject dup1 =
        JavaFileObjects.forSourceLines(
            "com.example.DupOne",
            "package com.example;",
            "import io.kestrel.aot.observability.HealthCheck;",
            "import io.kestrel.observability.HealthResult;",
            "@HealthCheck(name = \"dup\")",
            "public class DupOne implements io.kestrel.observability.HealthCheck {",
            "  @Override public HealthResult check() { return HealthResult.up(); }",
            "}");
    JavaFileObject dup2 =
        JavaFileObjects.forSourceLines(
            "com.example.DupTwo",
            "package com.example;",
            "import io.kestrel.aot.observability.HealthCheck;",
            "import io.kestrel.observability.HealthResult;",
            "@HealthCheck(name = \"dup\")",
            "public class DupTwo implements io.kestrel.observability.HealthCheck {",
            "  @Override public HealthResult check() { return HealthResult.up(); }",
            "}");
    assertThat(javac().withProcessors(new KestrelAotProcessor()).compile(dup1, dup2))
        .hadErrorContaining("Duplicate @HealthCheck name 'dup'");
  }

  @Test
  void shouldHandleHealthDisabledAndPrivateCtorAndPlainApp() throws Exception {
    JavaFileObject healthDisabled =
        JavaFileObjects.forSourceLines(
            "com.example.MetricsOnlyApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.observability.Observe;",
            "@Kestrel @Observe(health = false)",
            "public class MetricsOnlyApp {}");
    Compilation c1 = javac().withProcessors(new KestrelAotProcessor()).compile(healthDisabled);
    assertThat(c1).succeeded();
    String generated =
        c1.generatedSourceFile("com.example.MetricsOnlyApp_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(generated).contains(".health(false)");

    JavaFileObject plainApp =
        JavaFileObjects.forSourceLines(
            "com.example.PlainApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "@Kestrel public class PlainApp {}");
    Compilation c2 = javac().withProcessors(new KestrelAotProcessor()).compile(plainApp);
    assertThat(c2).succeeded();
    String plainGenerated =
        c2.generatedSourceFile("com.example.PlainApp_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(plainGenerated).doesNotContain("Observability");

    JavaFileObject privateCtor =
        JavaFileObjects.forSourceLines(
            "com.example.PrivateCtorCheck",
            "package com.example;",
            "import io.kestrel.aot.observability.HealthCheck;",
            "import io.kestrel.observability.HealthResult;",
            "@HealthCheck(name = \"priv\")",
            "public class PrivateCtorCheck implements io.kestrel.observability.HealthCheck {",
            "  private PrivateCtorCheck() {}",
            "  @Override public HealthResult check() { return HealthResult.up(); }",
            "}");
    assertThat(javac().withProcessors(new KestrelAotProcessor()).compile(privateCtor))
        .hadErrorContaining("accessible constructor");

    JavaFileObject blankEndpoint =
        JavaFileObjects.forSourceLines(
            "com.example.BlankEndpointApp",
            "package com.example;",
            "import io.kestrel.aot.annotations.Kestrel;",
            "import io.kestrel.aot.observability.Observe;",
            "@Kestrel @Observe(endpoint = \"   \")",
            "public class BlankEndpointApp {}");
    assertThat(javac().withProcessors(new KestrelAotProcessor()).compile(blankEndpoint))
        .hadErrorContaining("must be non-blank and start with '/'");
  }
}
