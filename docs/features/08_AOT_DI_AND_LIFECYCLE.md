# Feature: AOT DI, Resilience & Lifecycle

## Vision
Transition from manual instantiation to a reflection-free, compile-time dependency injection system and automate component registration. This phase completes the Kestrel infrastructure by providing a robust way to manage complex object graphs without the overhead of traditional DI containers.

## Technical Rationale
Dependency injection is essential for clean architecture, but runtime DI containers (like Guice or Spring) are slow and reflection-heavy. By implementing an AOT-based DI container, we generate the "Wiring" code at build-time. This also unlocks advanced testing features like selective controller isolation and easy mocking.

## Specification

### 1. JSR-330 Compliant DI
Support `@Inject` for constructors and `@Singleton` for scope management.
> **Strict AOT Rule**: The generated `DIContext` must perform direct constructor instantiation (`new MyService(new MyRepo())`) and not use a dynamic `Map<Class, Object>` registry for retrieval.

### 2. Automated Lifecycle Discovery
The AOT processor will scan for all classes implementing `LifecycleComponent` and automatically generate `ServiceLoader` entries, making registration invisible to the user.

### 3. AOT Testing Ergonomics
*   **Selective Testing**:
    ```java
    @KestrelTest(controllers = { ProductController.class })
    class ProductApiTest { ... } // Only Product-related routes are loaded
    ```
*   **Mocking Support**:
    ```java
    @KestrelTest
    class ProductApiTest {
        @MockBean
        ProductService mockService; // Automatically replaces the real singleton in DIContext
    }
    ```

## Implementation Plan
1.  **DI Generator**: Create an extension to scan for singletons and generate the static `DIContext` graph.
2.  **Controller Refactor**: Update `RouteAnnotationExtension` to fetch controllers from the `DIContext` instead of manual `new Controller()`.
3.  **Lifecycle Scanner**: Implement an extension to automate `LifecycleComponent` discovery and registry.
4.  **Metadata Injection**: Add `@GeneratedBy(Class<?> source)` annotation to generated providers to support selective testing.
5.  **Mocking Integration**: Refactor the test extension to support bean overrides in the generated bootstrap.