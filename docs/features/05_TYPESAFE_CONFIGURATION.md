# Feature: Typesafe Configuration

## Vision
Move away from string-based configuration lookups. Kestrel should allow developers to treat configuration as a first-class, typesafe object, fully integrated with AOT and Programmatic modes—without relying on runtime reflection or hidden magic.

## Technical Rationale
Standard configuration management often involves error-prone string keys and manual parsing, while typical framework binders (`bind(prefix, Class)`) rely on `java.lang.reflect` to inspect constructors and fields at runtime. To honor Kestrel's strict zero-reflection and programmatic-first principles, programmatic configuration must bind records via explicit, functional `ConfigReader<T>` mappers and typed accessors, passing `Config` to `RouteProvider.configure(Router, Config)` at startup so records are bound once rather than per request. The `@ConfigPrefix` AOT generator simply emits that exact same `ConfigReader<T>` and direct record constructor call at compile time, guaranteeing zero-reflection startup.

---

## Specification

### 1. Programmatic Core (`kestrel-core` — Workstream 1)

*   **Typed `Config` SPI (`@FunctionalInterface`)**:
    *   Single abstract method `Optional<String> getString(String key)` plus non-throwing `Optional` typed default accessors: `getInt`, `getLong`, `getDouble`, `getBoolean`, `getDuration` (ISO-8601 `PT...` and `ms`/`s`/`m`/`h`/`d` suffixes), and `getList` (comma-separated trimmed values). Invalid formats throw an unchecked `ConfigException` with key and value context.
    *   Scoped views and binding helpers: `prefixed(String prefix)`, `read(String prefix, ConfigReader<T> reader)`, plus factories `Config.load()` (`ServiceLoader` with `NoOpConfig` fallback) and `Config.fromMap(Map<String, String>)`.
*   **Explicit `ConfigReader<T>` & Startup Binding**:
    ```java
    public record DbConfig(String url, String user, int poolSize) {
      public static DbConfig read(Config config, String prefix) {
        var db = config.prefixed(prefix);
        return new DbConfig(
            db.getString("url").orElseThrow(),
            db.getString("user").orElseThrow(),
            db.getInt("poolSize").orElse(10));
      }
    }

    Kestrel.create()
        .config(Config.load())
        .routes((router, config) -> {
          DbConfig db = config.read("app.db", DbConfig::read);
          router.get("/db", (req, res) -> res.ok(db, DB_CONFIG_CODEC));
        })
        .start();
    ```
    *   `RouteProvider` exposes `default void configure(Router router, Config config)` alongside `KestrelBuilder.config(Config)` and `KestrelBuilder.routes(ConfigRouteProvider)`.
*   **4-Tier Resolution Precedence (`DefaultConfig`)**:
    1.  System Properties (`-Dapp.db.pool-size=...`)
    2.  Environment Variables (`APP_DB_POOL_SIZE=...`, normalizing both `.` and `-` to `_` in uppercase)
    3.  Profile-specific properties (`application-{profile}.properties` via `kestrel.profile` / `KESTREL_PROFILE`, supporting comma-separated profiles where later entries override earlier ones)
    4.  Default properties (`application.properties`)

### 2. AOT Annotation Binding (`@ConfigPrefix` & `@DefaultValue` — Workstream 2)

*   **Record-Level Reader Generation**:
    *   Annotating a record with `@ConfigPrefix("app.db")` generates a reflection-free `<Record>_ConfigReader implements ConfigReader<DbConfig>` calling the record's canonical constructor directly.
    *   Fields are **required** by default (throwing `ConfigException` when missing), wrapped with `Optional<T>` for optional fields, defaulted via `@DefaultValue("...")` on record components, and resolved with **kebab-case / camelCase fallback** (`poolSize` checks `app.db.pool-size` then `app.db.poolSize`).
*   **Controller Constructor & Route Method Injection**:
    *   Controllers can declare `@ConfigPrefix("app.db") DbConfig` in their constructor (bound once inside `<Controller>_RouteProvider.configure(Router, Config)` at startup) or as route method parameters alongside extended `@Value` support (`boolean`, `double`, `Duration`).

*(An optional Helidon Config bridge module for YAML/external enterprise sources is deferred until required.)*

---

## Implementation Plan

1.  **Workstream 1 — Core Typesafe Configuration (`kestrel-core`)**:
    *   Add `ConfigException`, `ConfigReader<T>`, and `ConfigRouteProvider`, extend `Config` with typed accessors, `prefixed`, `read`, `load`, and `fromMap`, and extend `DefaultConfig` with profile loading (`application-{profile}.properties`) and `-`/` .` env-var normalization.
    *   Add `KestrelBuilder.config(Config)`, `KestrelBuilder.routes(ConfigRouteProvider)`, `RouteProvider.configure(Router, Config)`, and update `HelidonKestrelBuilder` / `HelidonKestrel` to resolve config cleanly at startup.
    *   Add comprehensive unit and live HTTP wiring tests across `ConfigTest`, `DefaultConfigTest`, `NoOpConfigTest`, `HelidonKestrelBuilderTest`, and `HelidonKestrelConfigWiringTest`.
2.  **Workstream 2 — AOT `@ConfigPrefix` & `@DefaultValue` (`kestrel-aot-core-api`, `kestrel-aot-core`, examples)**:
    *   Add `@ConfigPrefix` and `@DefaultValue` in `kestrel-aot-core-api`.
    *   Add `ConfigPrefixAotExtension` to generate `<Record>_ConfigReader` and update `RouteAnnotationExtension` for startup constructor injection, route method `@ConfigPrefix` parameters, and `@Value` extensions (`boolean`, `double`, `Duration`).
    *   Add compile-testing coverage and example routes/integration tests in `kestrel-aot-example` and `kestrel-example`.
