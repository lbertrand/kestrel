# Feature: Dynamic Configuration (`kestrel-features-config`)

## Vision
Modern cloud-native services frequently receive configuration externally via mounted files, YAML/properties bundles, Kubernetes ConfigMaps/Secrets, or remote configuration endpoints—and must reflect updates at runtime without redeploying or restarting processes. Kestrel should support externalized and live-reloading configuration behind its library-agnostic `Config` SPI while preserving zero runtime reflection, startup-bound record ergonomics, and near-zero hot-path request cost.

## Technical Rationale
`kestrel-core` intentionally has minimal dependencies and ships a lightweight `DefaultConfig` covering JVM system properties, environment variables, and classpath `.properties` files. Adding YAML parsers or filesystem polling directly to `kestrel-core` would bloat every core user.

At the same time, naive dynamic configuration slows down every request if handlers must re-parse strings or rebuild configuration records per HTTP call:
1.  **Minimal Refresh Hook in `kestrel-core`**: Keeping `Config` as a `@FunctionalInterface`, adding `Subscription`, `onChange(Consumer<Config>)`, and `watch(String, ConfigReader<T>) -> ConfigRef<T>` lets startup-bound records update atomically off the request thread whenever an underlying `Config` snapshot reloads. Reading `configRef.get()` in an HTTP handler is a single `AtomicReference.get()` with zero parsing, zero allocations, and zero reflection.
2.  **Fail-Safe Reloading**: When a reload fails validation (such as an invalid integer or missing required field throwing `ConfigException`), `Config.watch` logs a warning and retains the last known good `T` snapshot instead of crashing or corrupting live traffic.
3.  **Library-Agnostic Provider (`kestrel-features-config`)**: Just as `kestrel-core` hides Helidon Níma behind `KestrelRequest`/`KestrelResponse` and `kestrel-media-json` hides Avaje JsonB behind `MediaCodec<T>`, `kestrel-features-config` wraps Helidon Config `4.5.7` (`helidon-config` + `helidon-config-yaml`) behind `io.kestrel.Config`. Public classes in `io.kestrel.config.*` expose zero Helidon types.
4.  **Explicit Wiring & Zero `ServiceLoader`**: `Config.load()` directly instantiates `DefaultConfig` without runtime `ServiceLoader` lookups. Applications opt into dynamic configuration explicitly via `DynamicConfig.create()` / `DynamicConfig.builder()` programmatically or `@ConfigSource(...)` in AOT mode.

---

## Specification

### 1. Core Refresh SPI (`kestrel-core`)

*   **`ConfigRef<T>` (`io.kestrel.ConfigRef<T> extends Supplier<T>, AutoCloseable`)**:
    *   `T get()`: Returns the current configuration snapshot.
    *   `default Config.Subscription onUpdate(Consumer<T> listener)`: Registers a callback notified only when a reload produces a changed snapshot (`!Objects.equals(prev, next)`).
    *   `@Override default void close() {}`: Detaches underlying refresh subscriptions cleanly without throwing checked exceptions.
    *   `static <T> ConfigRef<T> of(T value)`: Creates an immutable static `ConfigRef<T>` for programmatic wiring or tests.
*   **`Config` Extensions (`io.kestrel.Config`)**:
    *   `@FunctionalInterface interface Subscription extends AutoCloseable { @Override void close(); }`
    *   `default Subscription onChange(Consumer<Config> listener)`: Registers a snapshot refresh listener (no-op for static `Config` implementations).
    *   `default <T> ConfigRef<T> watch(String prefix, ConfigReader<T> reader)`: Eagerly binds initial `T` at startup (fail-fast if invalid), subscribes to `onChange(...)`, re-binds cleanly off-thread on change (retaining the last valid `T` on exception), and notifies `ConfigRef.onUpdate` listeners when changed.
    *   `prefixed(String prefix)` forwards `getString`, `getList`, and `onChange`.
    *   `static Config load()` directly returns `new DefaultConfig()`.
*   **Graceful Shutdown (`HelidonKestrel`)**:
    *   `HelidonKestrel.stop()` closes `this.config` when it implements `AutoCloseable`, stopping background file watchers or polling executors cleanly alongside `LifecycleComponent` instances.

### 2. AOT Integration (`kestrel-aot-core` + `kestrel-aot-features-config(-api)`)

*   **Triple-Module Symmetry**:
    *   `kestrel-aot-features-config-api`: Repeatable `@ConfigSource` and container `@ConfigSources` (`file`, `directory`, `classpath`, `url`, `optional`, `pollInterval`, `watch`).
    *   `kestrel-aot-features-config`: `ConfigAotExtension` validates `@ConfigSource` declarations on `@Kestrel` classes at compile time and contributes direct `DynamicConfig.builder()...build()` wiring into `<App>_AotApplication` via `contributeToApplication`, eliminating runtime `ServiceLoader` lookups.
*   **Live `ConfigRef<T>` Injection (`kestrel-aot-core`)**:
    *   `@ConfigPrefix` controller constructors and route methods may inject `ConfigRef<MyRecord>` instead of `MyRecord`.
    *   `ConfigCodegen` detects `io.kestrel.ConfigRef<T>` parameters and generates a direct call inside `<Controller>_RouteProvider.configure(Router, Config)`:
    ```java
    var ctorArg0 = startupConfig.watch("app.feature", FeatureConfig_ConfigReader.INSTANCE);
    ```
*   Controllers remain zero-reflection POJOs calling `featureConfig.get()` in route methods.
*   Compile-time validation rejects raw `ConfigRef`, `ConfigRef<NonRecord>`, and `ConfigRef<UnannotatedRecord>` without a parameter prefix.

### 3. Dynamic Provider Module (`kestrel-features-config`)

*   **`DynamicConfig implements Config, AutoCloseable`**:
    *   `DynamicConfig.create()` (and default constructor) resolves:
        1.  JVM System Properties (`-D...`)
        2.  Environment Variables (`.` and `-` normalized to `_` uppercase)
        3.  External file(s) from `kestrel.config.location` / `KESTREL_CONFIG_LOCATION` (comma-separated paths; `.yaml`, `.yml`, or `.properties`), watched via filesystem notifications or polled at `kestrel.config.poll-interval` / `KESTREL_CONFIG_POLL_INTERVAL`
        4.  Active classpath profile files from `kestrel.profile` / `KESTREL_PROFILE` (`application-{profile}.yaml`, `.yml`, `.properties`)
        5.  Base classpath files (`application.yaml`, `application.yml`, `application.properties`)
    *   Supports YAML sequences transparently in `getList(String key)` in addition to comma-separated strings.
    *   Exposes `reload()` for deterministic/manual refresh and `close()` to stop active Helidon watchers/pollers and owned daemon schedulers.
*   **`DynamicConfigBuilder`** (`DynamicConfig.builder()`):
    *   Fluent, Helidon-free builder supporting `file(Path)`, `optionalFile(Path)`, `directory(Path)` (Kubernetes ConfigMap/Secret trees), `optionalDirectory(Path)`, `classpath(String)`, `optionalClasspath(String)`, `map(Map<String, String>)`, `url(URI)`, `optionalUrl(URI)`, `pollEvery(Duration)`, `watchFiles()`, `disableSystemProperties()`, and `disableEnvironmentVariables()`.

---

## Implementation Plan

1.  **Workstream 1 — Core Refresh SPI & AOT `ConfigRef<T>` (`kestrel-core`, `kestrel-aot-core`)**:
    *   Add `ConfigRef<T>` and extend `Config` (`Subscription`, `onChange`, `watch`, `prefixed` forwarding, direct `Config.load() -> new DefaultConfig()`).
    *   Close `AutoCloseable` `Config` instances in `HelidonKestrel.stop()`.
    *   Update `ConfigCodegen` and `ConfigPrefixAotExtension` to recognize `ConfigRef<MyRecord>` and emit `startupConfig.watch(prefix, <Record>_ConfigReader.INSTANCE)`.
2.  **Workstream 2 — `kestrel-features-config` Dynamic Provider**:
    *   Add the `kestrel-features-config` Maven module depending on `helidon-config` + `helidon-config-yaml` and `kestrel-core`.
    *   Implement `DynamicConfig` (`DynamicConfig.create()`) and `DynamicConfigBuilder` hiding all Helidon Config APIs.
    *   Add comprehensive unit and live HTTP server reload tests (including YAML lists, 4-tier precedence, polling/manual reload, fail-safe invalid reload retention, `kestrel.config.location`, and graceful shutdown).
3.  **Workstream 3 — Symmetrical AOT Feature Modules (`kestrel-aot-features-config-api`, `kestrel-aot-features-config`)**:
    *   Add repeatable `@ConfigSource` / `@ConfigSources` metadata annotations in `kestrel-aot-features-config-api`.
    *   Implement `ConfigAotExtension` in `kestrel-aot-features-config` with compile-time source/refresh validation and direct `DynamicConfig.builder()` application contributions, wired into `kestrel-aot-example`.
