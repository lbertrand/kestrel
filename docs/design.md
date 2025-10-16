# Kestrel Framework: Product & Architecture Design Document

* **Status:** Active Development
* **Target:** Java 25 (Project Loom)
* **Testing Baseline:** JUnit 6

---

## Abstract

**Kestrel** is an opinionated Java framework for building high-performance, cloud-native backend applications. It provides the massive scalability of non-blocking I/O with the developer experience of simple, synchronous, blocking code by fully embracing Java's virtual threads (Project Loom) in **Java 25** and Ahead-of-Time (AOT) compilation.

The core philosophy is **"Write Blocking, Run Async."**

---

## 1. Vision & Philosophy (The "Why")

Kestrel is built on the conviction that with Java 25, the reactive paradigm (Flux/Mono) is no longer necessary for high concurrency.

* **Simplicity of Use, Power of Capability**: By removing reactive operators, stack traces become meaningful again. A `RuntimeException` in Kestrel points exactly to the line of business logic that failed, not to a deep event-loop trace.
* **Zero-Reflection Core**: Reflection slows down startup and increases memory usage. Kestrel replaces `Method.invoke()` with generated direct calls, making it "Native Image Ready" by design.
* **Minimalism**: We provide the "bones" (Core) and "muscles" (AOT). The user provides the "brain" (Business Logic).

---

## 2. Core Architecture & Pillars

### Pillar 1: Virtual Thread Primacy (The Loom Runtime)
Kestrel uses **Helidon Nima** as its HTTP engine because it is built specifically for Virtual Threads.

* **Threading Model**: Kestrel uses Helidon's virtual-thread-native web server. Each connection is handled by a new virtual thread, allowing for high concurrency without the complexity of asynchronous programming.
* **Pinning Detection**: Kestrel's performance suite specifically monitors "Pinning"—scenarios where a virtual thread is stuck to a carrier thread. Our design goal is to ensure 0% pinning in core framework code.

### Pillar 2: The Facade Abstraction (Implementation Hiding)
To ensure long-term maintainability, Kestrel creates a "Hard Boundary" between the user and the underlying server.
* **The Facade**: Users interact with `io.kestrel.KestrelRequest` and `io.kestrel.KestrelResponse`. These are thin wrappers around Helidon's `ServerRequest` and `ServerResponse`.
* **Media Abstraction**: Kestrel uses specific **Leaf Annotations** (e.g., `@ConsumesJson`, `@ProducesJson`) rather than generic media type strings. This hides the underlying serialization engine and improves compile-time validation.
* **Unified Parameter Binding**: Kestrel treats all incoming data (Path, Query, and Body) as content that requires unmarshalling. By leveraging a custom `MediaSupport` SPI, Kestrel ensures that type conversion is consistent across the entire request lifecycle, while remaining library-agnostic.

### Pillar 3: AOT Metaprogramming (Delegated Execution)
The `kestrel-aot-core` builds the application's wiring at compile time.
* **Colocated AOT Extensions**: To maintain strict modularity, AOT logic is colocated within the functional AOT modules. For example, the extension that handles JSON routes resides directly in `kestrel-aot-media-json`.
* **Delegated Media Handling**: Instead of carrying custom-generated codecs, Kestrel delegates to highly optimized engines like **Avaje JsonB**, hidden behind Kestrel's own `@Json` API.
* **Code Generation**: For a method annotated with `@ConsumesJson`, the processor generates a `RouteProvider` that calls `req.body(MyRecord.class)`. Kestrel delegates this to its internal `MediaContext`, which uses reflection-free mappers configured via the core builder.
* **Cross-Context Unmarshalling**: While Kestrel defaults to `text/plain` for Path and Query parameters, it supports "Cross-Context Unmarshalling." By providing a Media Type hint (e.g., via `@JsonQuery` or programmatic parameters), the framework can leverage complex AOT mappers to deserialize structured data from URL segments.
---

## 3. Deep Dive: Layers of Security

Kestrel does not treat security as a middleware "add-on" but as a core architectural requirement.

### Layer 1: Inherent Core Security (Tier 0)
* **Path Traversal Prevention**: The `StaticFiles` module uses `Path.normalize()` and validates that the requested path is a child of the configured root.
* **HTTP Strictness**: Leveraging Nima's parser, Kestrel enforces strict compliance, automatically rejecting protocol-level attacks like request smuggling.
* **Secure Default Headers**: Responses automatically include `X-Content-Type-Options: nosniff` and `X-Frame-Options: DENY`.

### Layer 2: AOT-Validated Application Security (Tier 1)
* **Stateless Authentication**: Primary focus on JWT validation.
* **Annotation-Driven RBAC**: Kestrel supports `@RolesAllowed`. The AOT processor reads these at build time and wraps the generated route handler in authorization checks.
* **CORS SPI**: A centralized CORS configuration that handles pre-flight `OPTIONS` requests at the framework level.

---

## 4. Module Ecosystem & Roadmap

### Tier 0: The Core (Stable)
* **`kestrel-core`**: Programmatic routing, built-in typesafe configuration, and the engine bridge.
* **`kestrel-aot-core-api`**: Core AOT metadata (`@Get`, `@Path`).
* **`kestrel-aot-core`**: The central AOT orchestrator.

### Tier 1: Essential Production Features (Active)
* **`kestrel-media-json`**: Standard JSON-B runtime implementation.
* **`kestrel-aot-media-json-api`**: Generic JSON metadata (`@Json`).
* **`kestrel-aot-media-json`**: Bridge to reflection-free AOT generation.
* **`kestrel-features-static-files`**: High-performance programmatic asset serving.
* **`kestrel-aot-features-static-files-api`**: Declarative static file markers.
* **`kestrel-aot-features-static-files`**: AOT registration for static assets.
* **`kestrel-testing` / `kestrel-aot-testing`**: Integrated testing primitives.

### Tier 2: IoC & Data Ecosystem (Planned)
* **`kestrel-aot-di`**: JSR-330 compliant compile-time Dependency Injection.
* **`kestrel-aot-jdbc`**: Virtual-thread-aware database access with AOT row mappers.
* **`kestrel-aot-http-client`**: Declarative client generated at compile-time.

---

## 5. Deliberate Trade-Offs

* **Build Time vs. Startup Time**: We trade build time for near-instant startup.
* **Blocking over Reactive**: We intentionally do not support `Flux` or `Mono`.
* **Specific over Generic**: We prefer specialized annotations (e.g., `@ConsumesJson`) over generic strings for better facade hiding and compile-time validation.
