package io.kestrel.aot.features.jdbc;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import io.kestrel.aot.core.KestrelAotProcessor;
import io.kestrel.jdbc.Migration;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MigrationsAotExtensionTest {

  @TempDir Path tempDir;

  @Test
  void discoversSortsAndGeneratesMigrationLifecycleOnKestrelApp() throws IOException {
    Path migrationsDir = Files.createDirectories(tempDir.resolve("db/migrations"));
    String sql2 = "CREATE INDEX idx_users_name ON users (name);";
    String sql1 = "CREATE TABLE users (id INT PRIMARY KEY, name VARCHAR(100));";
    Files.writeString(migrationsDir.resolve("V2__add_index.sql"), sql2);
    Files.writeString(migrationsDir.resolve("V1__create_users.sql"), sql1);

    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.App",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.jdbc.Migrations;
            import io.kestrel.jdbc.Database;
            import io.kestrel.jdbc.DatabaseConfig;

            @Kestrel
            @Migrations
            public class App {
              @Factory
              public static class DbFactory {
                @Bean
                public Database database() {
                  return Database.create(DatabaseConfig.builder("jdbc:h2:mem:aot_m1").build());
                }
              }
            }
            """);

    Compilation compilation = compileWithDir(app);
    assertThat(compilation).succeeded();

    JavaFileObject lifecycle =
        compilation
            .generatedFile(
                StandardLocation.SOURCE_OUTPUT, "com.example", "App_MigrationsLifecycle.java")
            .orElseThrow();
    String lifecycleSrc = lifecycle.getCharContent(false).toString();
    assertThat(lifecycleSrc).contains(".tableName(\"kestrel_schema_history\")");
    assertThat(lifecycleSrc).contains(Migration.checksum(sql1));
    assertThat(lifecycleSrc).contains(Migration.checksum(sql2));
    assertThat(lifecycleSrc.indexOf("create users")).isLessThan(lifecycleSrc.indexOf("add index"));

    JavaFileObject aotApp =
        compilation
            .generatedFile(StandardLocation.SOURCE_OUTPUT, "com.example", "App_AotApplication.java")
            .orElseThrow();
    String aotAppSrc = aotApp.getCharContent(false).toString();
    assertThat(aotAppSrc.indexOf("database()"))
        .isLessThan(aotAppSrc.indexOf("App_MigrationsLifecycle"));
  }

  @Test
  void supportsFactoryPlacementCustomTableBaselineAndNamedDatabase() throws IOException {
    Path customDir = Files.createDirectories(tempDir.resolve("sql/analytics"));
    Files.writeString(
        customDir.resolve("V1__init_events.sql"), "CREATE TABLE events (id BIGINT PRIMARY KEY);");

    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.AnalyticsApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.annotations.Named;
            import io.kestrel.aot.jdbc.Migrations;
            import io.kestrel.jdbc.Database;
            import io.kestrel.jdbc.DatabaseConfig;

            @Kestrel
            public class AnalyticsApp {
              @Factory
              @Migrations(
                  location = "sql/analytics",
                  tableName = "analytics_history",
                  baselineOnEmpty = true,
                  database = "analytics")
              public static class DbFactory {
                @Bean
                @Named("analytics")
                public Database analyticsDb() {
                  return Database.create(DatabaseConfig.builder("jdbc:h2:mem:aot_m2").build());
                }
              }
            }
            """);

    Compilation compilation = compileWithDir(app);
    assertThat(compilation).succeeded();

    JavaFileObject lifecycle =
        compilation
            .generatedFile(
                StandardLocation.SOURCE_OUTPUT,
                "com.example",
                "AnalyticsApp_DbFactory_MigrationsLifecycle.java")
            .orElseThrow();
    String src = lifecycle.getCharContent(false).toString();
    assertThat(src).contains("@Named(\"analytics\") Database database");
    assertThat(src).contains(".tableName(\"analytics_history\")");
    assertThat(src).contains(".baselineOnEmpty(true)");
  }

  @Test
  void rejectsInvalidTargetLocationTableNameAndDatabaseQualifier() {
    JavaFileObject nonKestrelNonFactory =
        JavaFileObjects.forSourceString(
            "com.example.BadTarget",
            """
            package com.example;

            import io.kestrel.aot.jdbc.Migrations;

            @Migrations
            public class BadTarget {}
            """);
    Compilation targetFail = compileWithDir(nonKestrelNonFactory);
    assertThat(targetFail).failed();
    assertThat(targetFail)
        .hadErrorContaining("@Migrations must be declared on a @Kestrel or @Factory class");

    JavaFileObject badTable =
        JavaFileObjects.forSourceString(
            "com.example.BadTableApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.jdbc.Migrations;

            @Kestrel
            @Migrations(tableName = "bad table; DROP")
            public class BadTableApp {}
            """);
    Compilation tableFail = compileWithDir(badTable);
    assertThat(tableFail).failed();
    assertThat(tableFail).hadErrorContaining("not a valid SQL identifier");

    JavaFileObject badDb =
        JavaFileObjects.forSourceString(
            "com.example.BadDbApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.jdbc.Migrations;

            @Kestrel
            @Migrations(database = "   ")
            public class BadDbApp {}
            """);
    Compilation dbFail = compileWithDir(badDb);
    assertThat(dbFail).failed();
    assertThat(dbFail).hadErrorContaining("@Migrations database qualifier must not be blank");
  }

  @Test
  void rejectsMissingDirectoryBadFilenameDuplicatesAndEmptySql() throws IOException {
    JavaFileObject app =
        JavaFileObjects.forSourceString(
            "com.example.ValidationApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bean;
            import io.kestrel.aot.annotations.Factory;
            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.jdbc.Migrations;
            import io.kestrel.jdbc.Database;
            import io.kestrel.jdbc.DatabaseConfig;

            @Kestrel
            @Migrations
            public class ValidationApp {
              @Factory
              public static class DbFactory {
                @Bean
                public Database database() {
                  return Database.create(DatabaseConfig.builder("jdbc:h2:mem:aot_m3").build());
                }
              }
            }
            """);

    // 1. Missing directory / no files
    Compilation missingDir = compileWithDir(app);
    assertThat(missingDir).failed();
    assertThat(missingDir).hadErrorContaining("No SQL migration files found");

    // 2. Invalid filename
    Path migrationsDir = Files.createDirectories(tempDir.resolve("db/migrations"));
    Path badFile = migrationsDir.resolve("init.sql");
    Files.writeString(badFile, "SELECT 1;");
    Compilation badName = compileWithDir(app);
    assertThat(badName).failed();
    assertThat(badName).hadErrorContaining("Invalid migration filename 'init.sql'");
    Files.delete(badFile);

    // 3. Version <= 0
    Path zeroFile = migrationsDir.resolve("V0__zero.sql");
    Files.writeString(zeroFile, "SELECT 1;");
    Compilation zeroVersion = compileWithDir(app);
    assertThat(zeroVersion).failed();
    assertThat(zeroVersion).hadErrorContaining("Migration version must be >= 1");
    Files.delete(zeroFile);

    // 4. Duplicate versions
    Path v1a = migrationsDir.resolve("V1__first.sql");
    Path v1b = migrationsDir.resolve("V01__second.sql");
    Files.writeString(v1a, "CREATE TABLE a (id INT);");
    Files.writeString(v1b, "CREATE TABLE b (id INT);");
    Compilation dupVersion = compileWithDir(app);
    assertThat(dupVersion).failed();
    assertThat(dupVersion).hadErrorContaining("Duplicate migration version V1");
    Files.delete(v1b);

    // 5. Comment-only / empty SQL
    Files.writeString(v1a, "-- nothing executable\n/* still empty */");
    Compilation emptySql = compileWithDir(app);
    assertThat(emptySql).failed();
    assertThat(emptySql).hadErrorContaining("Invalid SQL in migration 'V1__first.sql'");
  }

  @Test
  void failsWhenNoDatabaseBeanIsAvailable() throws IOException {
    Path migrationsDir = Files.createDirectories(tempDir.resolve("db/migrations"));
    Files.writeString(migrationsDir.resolve("V1__init.sql"), "CREATE TABLE t (id INT);");

    JavaFileObject appWithoutDb =
        JavaFileObjects.forSourceString(
            "com.example.NoDbApp",
            """
            package com.example;

            import io.kestrel.aot.annotations.Kestrel;
            import io.kestrel.aot.jdbc.Migrations;

            @Kestrel
            @Migrations
            public class NoDbApp {}
            """);

    Compilation compilation = compileWithDir(appWithoutDb);
    assertThat(compilation).failed();
    assertThat(compilation)
        .hadErrorContaining(
            "Unsupported constructor parameter 'database' of type io.kestrel.jdbc.Database");
  }

  private Compilation compileWithDir(JavaFileObject source) {
    return javac()
        .withProcessors(new KestrelAotProcessor())
        .withOptions("-Akestrel.migrations.dir=" + tempDir.toAbsolutePath())
        .compile(source);
  }
}
