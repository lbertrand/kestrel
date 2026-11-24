# Feature: Java 25 Project Leyden AOT Cache & Compact Object Headers

## Vision
Establish **Java 25 Project Leyden** (JEPs 514 & 515) and **Compact Object Headers** (JEP 519) as Kestrel's Tier-1 cloud-native deployment target—delivering rapid startup, faster JIT warmup, and reduced memory footprint while preserving full C2 peak throughput and JFR diagnostics.

## Technical Rationale
Kestrel's zero-reflection AOT architecture already eliminates classpath scanning, `ServiceLoader` discovery, and reflective proxy generation at startup. Combining Kestrel's flat `<App>_AotApplication` bootstrap with Java 25's single-step **Project Leyden AOT Cache** (`-XX:AOTCacheOutput=app.aot` / `-XX:AOTCache=app.aot`) and **Compact Object Headers** (`-XX:+UseCompactObjectHeaders`, shrinking object headers from 96–128 bits to 64 bits) captures loaded classes, linked metadata, and profile data ahead of time without closed-world Native Image constraints or `reflect-config.json` maintenance.

## Specification

### 1. Leyden Training & Cache Workflow
*   Single-command training profile generating `app.aot` from `kestrel-example` and `kestrel-aot-example` fat JARs using Java 25 (`-XX:AOTCacheOutput=app.aot`) during an automated warmup smoke pass.
*   Runtime execution profile launching with `-XX:AOTCache=app.aot -XX:+UseCompactObjectHeaders`.

### 2. Benchmark & Footprint Comparison
*   Update `scripts/` and `kestrel-performance-tests` to measure and compare:
    1.  **Baseline HotSpot** (Programmatic & AOT)
    2.  **HotSpot + Compact Object Headers** (`-XX:+UseCompactObjectHeaders`)
    3.  **HotSpot + Leyden AOT Cache + Compact Object Headers** (`-XX:AOTCache=app.aot -XX:+UseCompactObjectHeaders`)
*   Captured metrics:
    *   Process startup to port-ready & **time-to-first-request** (ms)
    *   Early-window warmup throughput & p99 latency
    *   Heap live set & process RSS (MB) under sustained load

## Implementation Plan
1.  **Training & Launch Scripts**: Add `scripts/build-leyden-cache.sh` (or `--leyden` mode in `scripts/run-performance-tests.sh`) automating training-run warmup and `-XX:AOTCache` execution on Java 25.
2.  **Maven Profile / Documentation**: Document recommended production JVM flags (`-XX:AOTCache`, `-XX:+UseCompactObjectHeaders`) and verify fat-JAR compatibility across all Kestrel features (`JsonCodec`, `DynamicConfig`, `Observability`, `Cors`, `StaticFiles`).
3.  **Verification**: Run before/after startup, warmup, RSS, and Gatling benchmarks on `kestrel-example` and `kestrel-aot-example` and record observed baselines.
