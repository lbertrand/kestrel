# Feature: AOT Compile-Time Wiring, Lifecycle & Testing Ergonomics

## Vision
Provide compile-time, reflection-free dependency wiring and automated lifecycle management in AOT mode by emitting flat, topologically sorted Java instantiations directly into `<App>_AotApplication.createApp()`, alongside ergonomic slice testing (`@KestrelAotTest(controllers = ...)` and `@MockBean`).

## Technical Rationale
Programmatic Kestrel applications already wire dependencies directly in plain Java (`new Service(new Repo(ds))`). AOT applications should generate the exact same flat Java wiring at build time—without any runtime DI container, proxy generation, or `Map<Class<?>, Object>` bean registry in production startup.

## Specification

### 1. Kestrel-Native Wiring Annotations (`kestrel-aot-core-api`)
*   `@Singleton` (`@Target(TYPE)`): Marks a concrete class as a compile-time singleton bean.
*   `@Factory` (`@Target(TYPE)`) & `@Bean` (`@Target(METHOD)`): Marks a factory class and its factory methods producing managed beans.
*   `@Inject` (`@Target(CONSTRUCTOR)`): Optional constructor marker to disambiguate when a class declares multiple accessible constructors.
*   **Strict Flat Codegen**: `<App>_AotApplication.createApp()` emits flat local variables in topological order (`var repo = new InMemoryProductStore(...); builder.addComponent(repo); builder.routes(new ApiRoutes_RouteProvider(new ApiRoutes(repo)));`).

### 2. Graph Resolution & Diagnostics
*   Single accessible constructor auto-injected; `@Inject` required only when multiple constructors are ambiguous.
*   Interface-to-single-implementation binding (`Types.isAssignable`), with compile-time errors on missing or ambiguous candidates.
*   Automatic inline injection of `io.kestrel.Config`, `@Value`, `@ConfigPrefix` records, and `ConfigRef<T>` into `@Singleton`, `@Factory`, `@Bean`, `@Path` controllers, global `@ExceptionHandler` owners, and `@HealthCheck` classes.
*   Compile-time cycle detection reporting the full dependency cycle path.

### 3. Automated Lifecycle & Reverse Shutdown
*   Any `@Singleton` or `@Bean` implementing `LifecycleComponent` is automatically registered via `builder.addComponent(...)` in topological startup order (zero `ServiceLoader` lookups).
*   Any `@Singleton` or `@Bean` implementing `AutoCloseable` (and not already `LifecycleComponent`) is automatically wrapped with `LifecycleComponent.fromCloseable(...)` and registered for shutdown.
*   `HelidonKestrel.stop()` stops components in **reverse** registration order so dependents shut down before their dependencies.

### 4. AOT Testing & Mocking Ergonomics (`kestrel-aot-testing`)
*   `*_RouteProvider` always exposes `public <Controller>_RouteProvider(<Controller> controller)` for pure programmatic slice testing (while keeping a no-arg constructor when the controller has no DI bean dependencies).
*   `KestrelApplication.createApp(Set<Class<?>> controllers, Map<Class<?>, Object> overrides)` allows test-only selective controller loading and bean overrides without affecting production `createApp()`.
*   `@KestrelAotTest(controllers = { ... })` + library-agnostic `@MockBean` support user-supplied fakes/stubs as well as optional Mockito auto-mocking when Mockito is on the test classpath.

## Implementation Plan
1.  **Core Runtime (`kestrel-core`)**: Add `LifecycleComponent.fromCloseable(...)`, reverse-order component shutdown in `HelidonKestrel.stop()`, and `KestrelApplication.createApp(Set, Map)`.
2.  **Metadata & SPI (`kestrel-aot-core-api`)**: Add `@Singleton`, `@Factory`, `@Bean`, `@Inject`, `BeanWiringContext`, and `KestrelAotExtension` hooks.
3.  **Compile-Time Graph (`kestrel-aot-core`)**: Implement `BeanConstructorResolver`, `BeanWiringExtension`, and `BeanGraphPlanner`, and wire `RouteAnnotationExtension`, `ExceptionHandlerAotExtension`, and `CoreAotExtension` through `BeanWiringContext`.
4.  **Feature Extensions**: Update `ConfigAotExtension` (`configExpression()`) and `ObservabilityAotExtension` (`requiredBeans()` + constructor-injected `@HealthCheck`s).
5.  **Testing (`kestrel-aot-testing`) & Example (`kestrel-aot-example`)**: Add `@MockBean`, `@KestrelAotTest(controllers = ...)`, `KestrelAotTestExtension`, `ProductStore` / `InMemoryProductStore`, and `ApiRoutesSliceTest`.
