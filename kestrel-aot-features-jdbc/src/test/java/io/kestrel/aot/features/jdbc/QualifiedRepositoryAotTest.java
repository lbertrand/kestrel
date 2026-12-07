package io.kestrel.aot.features.jdbc;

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

class QualifiedRepositoryAotTest {

  @Test
  void generatesNamedDatabaseConstructorParameterAndWiresEndToEnd() throws IOException {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.annotations.Named;
            import io.kestrel.aot.annotations.Path;
            import io.kestrel.aot.jdbc.Query;
            import io.kestrel.aot.jdbc.Repository;
            import io.kestrel.aot.jdbc.RowMapped;
            import io.kestrel.jdbc.Database;
            import io.kestrel.jdbc.DatabaseConfig;

            @Kestrel
            public class App {
              @Factory
              public static class DbFactory {
                @Bean
                @Named("primary")
                public Database primaryDb() {
                  return Database.create(DatabaseConfig.builder("jdbc:h2:mem:q_p").build());
                }

                @Bean
                @Named("analytics")
                public Database analyticsDb() {
                  return Database.create(DatabaseConfig.builder("jdbc:h2:mem:q_a").build());
                }
              }

              @RowMapped
              public record MetricRow(long total) {}

              @Repository(database = "analytics")
              public interface AnalyticsRepo {
                @Query("SELECT COUNT(id) AS total FROM events")
                long countEvents();
              }

              @Path("/metrics")
              public static class MetricsRoutes {
                private final AnalyticsRepo repo;

                public MetricsRoutes(AnalyticsRepo repo) {
                  this.repo = repo;
                }

                @Get
                public String count() {
                  return Long.toString(repo.countEvents());
                }
              }
            }
            """);

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(app);
    assertThat(compilation).succeeded();

    JavaFileObject repoImpl =
        compilation
            .generatedFile(
                StandardLocation.SOURCE_OUTPUT, "com.example", "App_AnalyticsRepo_Impl.java")
            .orElseThrow();
    assertThat(repoImpl.getCharContent(false).toString())
        .contains("@Named(\"analytics\") Database database");

    JavaFileObject appSource =
        compilation
            .generatedFile(StandardLocation.SOURCE_OUTPUT, "com.example", "App_AotApplication.java")
            .orElseThrow();
    assertThat(appSource.getCharContent(false).toString()).contains("analyticsDb()");
  }

  @Test
  void rejectsBlankRepositoryDatabaseQualifier() {
    JavaFileObject bad =
        JavaFileObjects.forSourceString(
            "com.example.BadRepo",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Query;
            import io.kestrel.aot.jdbc.Repository;

            @Repository(database = "   ")
            public interface BadRepo {
              @Query("SELECT 1 AS n")
              int one();
            }
            """);

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(bad);
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining("@Repository database qualifier must not be blank");
  }
}
