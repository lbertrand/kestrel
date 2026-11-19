# Feature: Typesafe Configuration

## Vision
Move away from string-based configuration lookups. Kestrel should allow developers to treat configuration as a first-class, typesafe object, fully integrated with AOT and Programmatic modes—without relying on runtime reflection or hidden magic.

## Technical Rationale
Standard configuration management often involves error-prone string keys and manual parsing, while typical framework binders (`bind(prefix, Class)`) rely on `java.lang.reflect` to inspect constructors and fields at runtime. To honor Kestrel's strict zero-reflection and programmatic-first principles, programmatic configuration must bind records via explicit, functional `ConfigReader<T>` mappers and typed accessors. The `@ConfigPrefix` AOT generator simply emits that exact same direct record constructor call at compile time, guaranteeing zero-reflection startup.

## Specification

### 1. Zero-Reflection Record Binding (Programmatic)
Developers retrieve typed values or bind records explicitly via `ConfigReader<T>` without runtime reflection:
```java
public record DbConfig(String url, String user, int poolSize) {
  public static DbConfig read(Config config, String prefix) {
    return new DbConfig(
        config.getString(prefix + ".url").orElseThrow(),
        config.getString(prefix + ".user").orElseThrow(),
        config.getInt(prefix + ".poolSize").orElse(10));
  }
}

Kestrel.create().routes(r -> {
    DbConfig db = config.read("app.db", DbConfig::read);
    r.get("/db", (req, res) -> res.ok(db, DB_CONFIG_CODEC));
});
```

### 2. Annotation-Based Injection (AOT)
`@ConfigPrefix` generates the exact same constructor-binding call at build time:
```java
@Path("/api")
public class MyController {
    private final DbConfig db;

    // AOT detects @ConfigPrefix and generates:
    // new DbConfig(config.getString("app.db.url")..., ...)
    public MyController(@ConfigPrefix("app.db") DbConfig db) {
        this.db = db;
    }
}
```

### 3. Resolution Order (Precedence)
Configuration is resolved in the following priority:
1.  System Properties (`-Dapp.port=...`)
2.  Environment Variables (`APP_PORT=...`)
3.  Profile-specific properties (`application-{profile}.properties`)
4.  Default properties (`application.properties`)

## Implementation Plan
1.  **Core Extension**: Add `getBoolean`, `getDuration`, `getDouble`, and `read(String prefix, ConfigReader<T> reader)` to `io.kestrel.Config`.
2.  **Built-in Provider**: Extend `DefaultConfig` in `kestrel-core` with profile support (`application-{profile}.properties`) and full typed accessors without reflection.
3.  **Config Reader SPI**: Introduce `ConfigReader<T>` functional interface in `kestrel-core` for explicit zero-reflection record/POJO binding in programmatic mode.
4.  **Helidon Bridge**: Create an optional module wrapping Helidon Config for enterprise sources (YAML, dynamic sources) behind `io.kestrel.Config`.
5.  **AOT Config Extension**: Implement a `KestrelAotExtension` to generate static, zero-reflection binding code for `@ConfigPrefix`-annotated records and controller parameters.
