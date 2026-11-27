# Phase 35: Bounded Cache & Singleflight (Triple-Module)

## 1. Vision

High-concurrency virtual-thread services often cache hot lookups (configurations, permissions, product details, JWKS/API responses). Under load, a naive cache suffers from **cache stampedes (thundering herds)**: when a hot key expires, hundreds of virtual threads miss simultaneously and flood the database or downstream API. Conversely, proxy-based `@Cacheable` annotations introduce runtime magic, break `final` classes, and fail on self-invocation.

Phase 35 provides a **symmetrical Triple-Module (`kestrel-features-cache`, `kestrel-aot-features-cache-api`, `kestrel-aot-features-cache`)** implementing an explicit, zero-reflection, bounded TTL/LRU **`Cache<K, V>` with built-in Singleflight miss coalescing**.

---

## 2. Technical Rationale

* **Singleflight Miss Coalescing**: Inside `cache.get(key, loader)`, concurrent virtual-thread misses for the same key coalesce onto a single in-flight `CompletableFuture` loader execution. One virtual thread computes the value while sibling callers await it without pinning carrier threads; if the loader fails, the in-flight entry clears cleanly and all waiters observe the exception.
* **No `@Cacheable` Proxy Magic**: Keeping `cache.get(key, () -> repo.findById(key))` explicit preserves Kestrel's no-magic rule, works on `final` classes, and makes invalidation (`invalidate(key)`, `invalidateAll()`) trivial.
* **Bounded Memory & Lock-Free Reads**: `Cache<K, V>` enforces `maxSize` (LRU/FIFO bounded eviction) and `ttl` using `ConcurrentHashMap` + `ReentrantLock` eviction + `Clock` injection (for deterministic unit tests), zero `synchronized` methods, and zero `ThreadLocal`.
* **Triple-Module AOT Integration**: `@CacheSpec(name, maxSize, ttl)` registers typed/named `Cache<K, V>` beans at compile time via `@Named` qualifiers (`BeanGraphPlanner`) and `LifecycleComponent` cleanup on shutdown, with optional `CacheHealthCheck` (`kestrel-features-observability` `<optional>true</optional>`).

---

## 3. Specification

### 3.1 Runtime (`kestrel-features-cache` — `io.kestrel.cache`)
* **`Cache<K, V>` (`implements LifecycleComponent, AutoCloseable`)**:
  * `Cache.builder(String name)` with `maxSize(int)`, `ttl(Duration)`, `clock(Clock)`.
  * `V get(K key, Callable<V> loader)` (singleflight coalescing on miss; returns cached value if non-expired).
  * `Optional<V> getIfPresent(K key)`, `void put(K key, V value)`, `void invalidate(K key)`, `void invalidateAll()`.
  * `CacheStats stats()` (`name`, `size`, `maxSize`, `hits`, `misses`, `coalescedMisses`, `evictions`, `loadFailures`, `hitRate()`).
* **`CacheHealthCheck implements HealthCheck`** (`<optional>true</optional>` observability dependency):
  * Reports cache status and `CacheStats` metrics.

### 3.2 AOT API & Processor (`kestrel-aot-features-cache-api` & `kestrel-aot-features-cache`)
* **`@CacheSpec` (`io.kestrel.aot.cache.CacheSpec`)**:
  * Repeatable annotation (`@Target(ElementType.TYPE)`, `@Retention(RetentionPolicy.CLASS)`) declared on `@Kestrel` or `@Factory` classes.
  * Attributes: `String name()`, `int maxSize() default 1000`, `String ttl() default "PT5M"`.
* **Compile-Time Validation (`CacheAotExtension`)**:
  * Validates non-blank unique `name`, `maxSize >= 1`, positive ISO-8601 `ttl`.
  * Emits direct `Cache.builder(...)` `@Named` bean definitions + `LifecycleComponent` registration into `<App>_AotApplication` with zero reflection.

---

## 4. Implementation Plan

1. Create `kestrel-features-cache` (`Cache`, `CacheStats`, `CacheHealthCheck`) with singleflight concurrency, TTL expiry, eviction, and `Clock` tests (`>= 85%` Pitest).
2. Create `kestrel-aot-features-cache-api` (`@CacheSpec`, `@CacheSpecs`) and `kestrel-aot-features-cache` (`CacheAotExtension`) with `compile-testing` verification.
3. Wire all 3 modules into `pom.xml`, `kestrel-bom`, `kestrel-aot-processors`, and `kestrel-architecture-tests`.
4. Verify with Spotless, full reactor `./mvnw clean verify`, and Pitest.
