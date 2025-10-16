# Feature: Typesafe Configuration

## Vision
Move away from string-based configuration lookups. Kestrel should allow developers to treat configuration as a first-class, typesafe object, fully integrated with AOT and Programmatic modes.

## Technical Rationale
Standard configuration management often involves error-prone string keys and manual parsing. By binding configuration to Java Records, we gain compile-time safety and IDE support. To maintain Kestrel's performance standards, the AOT generator will perform these bindings at build-time, ensuring zero-reflection startup.

## Specification

### 1. Record Binding (Programmatic)
Developers can retrieve a fully populated record from the config.
```java
public record DbConfig(String url, String user, int poolSize) {}

Kestrel.create().routes(r -> {
    r.get("/db", (req, res, config) -> {
        // Automatically binds app.db.url, app.db.user, etc.
        DbConfig db = config.bind("app.db", DbConfig.class);
        res.ok(db);
    });
});
```

### 2. Annotation-Based Injection (AOT)
Inject the bound record directly into the controller constructor.
```java
@Path("/api")
public class MyController {
    private final DbConfig db;

    // AOT detects @ConfigPrefix and generates the zero-reflection binding logic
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
1.  **Core Extension**: Add `getBoolean`, `getDuration`, and `getDouble` to `io.kestrel.Config`.
2.  **Built-in Provider**: Implement `DefaultConfig` in `kestrel-core` with hierarchical lookup.
3.  **Reflection Binder**: Implement the `bind(prefix, class)` logic for programmatic mode.
4.  **Helidon Bridge**: Create an optional module that wraps Helidon's advanced config engine for enterprise features (YAML, Git).
5.  **AOT Config Extension**: Implement an AOT extension to generate static binding code for `@ConfigPrefix` annotated parameters.
