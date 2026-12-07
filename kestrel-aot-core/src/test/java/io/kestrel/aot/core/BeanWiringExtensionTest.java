package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import javax.tools.JavaFileObject;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class BeanWiringExtensionTest {

  private Compilation compileSources(JavaFileObject... sources) {
    return javac()
        .withOptions("-implicit:none")
        .withProcessors(new KestrelAotProcessor())
        .compile(sources);
  }

  @Test
  void shouldWireSingletonsFactoriesInterfacesConfigLifecycleAndHandlers() throws Exception {
    JavaFileObject appCfg =
        JavaFileObjects.forSourceString(
            "com.example.DbConfig",
            """
            package com.example;
            import io.kestrel.aot.annotations.ConfigPrefix;
            import io.kestrel.aot.annotations.DefaultValue;
            @ConfigPrefix("db")
            public record DbConfig(@DefaultValue("jdbc:mem") String url) {}
            """);

    JavaFileObject storeIface =
        JavaFileObjects.forSourceString(
            "com.example.ItemStore",
            """
            package com.example;
            public interface ItemStore { String get(long id); }
            """);

    JavaFileObject storeImpl =
        JavaFileObjects.forSourceString(
            "com.example.InMemoryItemStore",
            """
            package com.example;
            import io.kestrel.LifecycleComponent;
            import io.kestrel.aot.annotations.Inject;
            import io.kestrel.aot.annotations.Singleton;
            import java.time.Duration;
            @Singleton
            public class InMemoryItemStore implements ItemStore, LifecycleComponent {
              private final DbConfig cfg;
              public InMemoryItemStore() { this.cfg = new DbConfig("default"); }
              @Inject public InMemoryItemStore(DbConfig cfg) { this.cfg = cfg; }
              @Override public String get(long id) { return cfg.url() + ":" + id; }
              @Override public void start() {}
              @Override public void stop(Duration timeout) {}
            }
            """);

    JavaFileObject closeableClient =
        JavaFileObjects.forSourceString(
            "com.example.AuditClient",
            """
            package com.example;
            public class AuditClient implements AutoCloseable {
              @Override public void close() {}
            }
            """);

    JavaFileObject factory =
        JavaFileObjects.forSourceString(
            "com.example.AppFactory",
            """
            package com.example;
            import io.kestrel.Config;
            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Value;
            @Factory
            public class AppFactory {
              @Bean
              public AuditClient auditClient(Config cfg, @Value("audit.tag") String tag) {
                return new AuditClient();
              }
            }
            """);

    JavaFileObject routes =
        JavaFileObjects.forSourceString(
            "com.example.ItemRoutes",
            """
            package com.example;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.annotations.PathParam;
            @Path("/items")
            public class ItemRoutes {
              private final ItemStore store;
              private final AuditClient audit;
              public ItemRoutes(ItemStore store, AuditClient audit) {
                this.store = store;
                this.audit = audit;
              }
              @Get("/{id}") public String get(@PathParam("id") long id) {
                return store.get(id);
              }
            }
            """);

    JavaFileObject exHandler =
        JavaFileObjects.forSourceString(
            "com.example.GlobalErrors",
            """
            package com.example;
            import io.kestrel.aot.annotations.ExceptionHandler;
            public class GlobalErrors {
              private final AuditClient audit;
              public GlobalErrors(AuditClient audit) { this.audit = audit; }
              @ExceptionHandler(status = 400)
              public String handleIllegal(IllegalArgumentException ex) { return ex.getMessage(); }
            }
            """);

    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.MyApp",
            """
            package com.example;
            import io.kestrel.aot.annotations.Kestrel;
            @Kestrel public class MyApp {}
            """);

    Compilation compilation =
        compileSources(
            appCfg, storeIface, storeImpl, closeableClient, factory, routes, exHandler, app);
    assertThat(compilation).succeeded();

    String generatedApp =
        compilation
            .generatedSourceFile("com.example.MyApp_AotApplication")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(generatedApp)
        .contains("var startupConfig = Config.load();")
        .contains("builder.config(startupConfig);")
        .contains("new InMemoryItemStore(")
        .contains("builder.addComponent(LifecycleComponent.fromCloseable(")
        .contains("builder.routes(new ItemRoutes_RouteProvider(")
        .contains("builder.exceptionMapper(new KestrelGeneratedExceptionMapper(")
        .contains("createApp(Set<Class<?>> controllers, Map<Class<?>, Object> overrides)")
        .contains("controllers.contains(ItemRoutes.class)");

    String providerCode =
        compilation
            .generatedSourceFile("com.example.ItemRoutes_RouteProvider")
            .orElseThrow()
            .getCharContent(false)
            .toString();
    assertThat(providerCode).contains("public ItemRoutes_RouteProvider(ItemRoutes controller)");
  }

  @Test
  void shouldReportCycleMissingAmbiguousAndInvalidBeanErrors() {
    JavaFileObject cycleA =
        JavaFileObjects.forSourceString(
            "com.example.CycleA",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            @Singleton public class CycleA { public CycleA(CycleB b) {} }
            """);
    JavaFileObject cycleB =
        JavaFileObjects.forSourceString(
            "com.example.CycleB",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            @Singleton public class CycleB { public CycleB(CycleA a) {} }
            """);
    Compilation cycle = compileSources(cycleA, cycleB);
    assertThat(cycle).failed();
    assertThat(cycle).hadErrorContaining("Circular dependency detected");

    JavaFileObject iface =
        JavaFileObjects.forSourceString(
            "com.example.Repo",
            """
            package com.example;
            public interface Repo {}
            """);
    JavaFileObject impl1 =
        JavaFileObjects.forSourceString(
            "com.example.RepoOne",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            @Singleton public class RepoOne implements Repo {}
            """);
    JavaFileObject impl2 =
        JavaFileObjects.forSourceString(
            "com.example.RepoTwo",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            @Singleton public class RepoTwo implements Repo {}
            """);
    JavaFileObject consumer =
        JavaFileObjects.forSourceString(
            "com.example.RepoConsumer",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            @Singleton public class RepoConsumer { public RepoConsumer(Repo repo) {} }
            """);
    Compilation ambiguous = compileSources(iface, impl1, impl2, consumer);
    assertThat(ambiguous).failed();
    assertThat(ambiguous).hadErrorContaining("Ambiguous bean candidates");

    JavaFileObject beanOutsideFactory =
        JavaFileObjects.forSourceString(
            "com.example.BadBeanHolder",
            """
            package com.example;
            import io.kestrel.aot.annotations.Bean;
            public class BadBeanHolder { @Bean public String value() { return "x"; } }
            """);
    Compilation outside = compileSources(beanOutsideFactory);
    assertThat(outside).failed();
    assertThat(outside).hadErrorContaining("@Bean method must be declared inside a @Factory");

    JavaFileObject abstractSingleton =
        JavaFileObjects.forSourceString(
            "com.example.AbsSingleton",
            """
            package com.example;
            import io.kestrel.aot.annotations.Singleton;
            @Singleton public abstract class AbsSingleton {}
            """);
    Compilation abs = compileSources(abstractSingleton);
    assertThat(abs).failed();
    assertThat(abs).hadErrorContaining("concrete non-private class");

    JavaFileObject multiInject =
        JavaFileObjects.forSourceString(
            "com.example.MultiInject",
            """
            package com.example;
            import io.kestrel.aot.annotations.Inject;
            import io.kestrel.aot.annotations.Singleton;
            @Singleton public class MultiInject {
              @Inject public MultiInject() {}
              @Inject public MultiInject(String x) {}
            }
            """);
    Compilation multi = compileSources(multiInject);
    assertThat(multi).failed();
    assertThat(multi).hadErrorContaining("Multiple @Inject constructors");

    JavaFileObject primitiveBean =
        JavaFileObjects.forSourceString(
            "com.example.BadFactory",
            """
            package com.example;
            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            @Factory public class BadFactory {
              @Bean public int num() { return 1; }
            }
            """);
    Compilation prim = compileSources(primitiveBean);
    assertThat(prim).failed();
    assertThat(prim).hadErrorContaining("non-void reference type");
  }
}
