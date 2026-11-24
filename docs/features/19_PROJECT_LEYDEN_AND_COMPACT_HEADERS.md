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
1.  **Training & Launch Scripts**: Add [`scripts/build-leyden-cache.sh`](../../scripts/build-leyden-cache.sh), [`scripts/benchmark-leyden.sh`](../../scripts/benchmark-leyden.sh), and `--leyden` / `--compact-headers` modes in [`scripts/run-performance-tests.sh`](../../scripts/run-performance-tests.sh) automating training-run warmup and `-XX:AOTCache` execution on Java 25.
2.  **Maven Profile / Documentation**: Document recommended production JVM flags (`-XX:AOTCache`, `-XX:+UseCompactObjectHeaders`) and verify fat-JAR compatibility across all Kestrel features (`JsonCodec`, `DynamicConfig`, `Observability`, `Cors`, `StaticFiles`).
3.  **Verification**: Run before/after startup, warmup, RSS, and Gatling benchmarks on `kestrel-example` and `kestrel-aot-example` and record observed baselines.

## Usage & Production JVM Flags

### 1. Build Fat JARs and Train Leyden AOT Caches
```bash
# Train caches for both kestrel-example and kestrel-aot-example (with -XX:+UseCompactObjectHeaders)
./scripts/build-leyden-cache.sh --mode both --build
```
Outputs:
*   `kestrel-example/target/kestrel-example-1.0.0-SNAPSHOT.aot` (~35.2 MB)
*   `kestrel-aot-example/target/kestrel-aot-example-1.0.0-SNAPSHOT.aot` (~35.6 MB)

### 2. Recommended Production Launch Flags
```bash
java -Xms256m -Xmx256m \
  -XX:+UseCompactObjectHeaders \
  -XX:AOTCache=kestrel-aot-example-1.0.0-SNAPSHOT.aot \
  -jar kestrel-aot-example-1.0.0-SNAPSHOT-jar-with-dependencies.jar
```

> [!IMPORTANT]
> **Java 25 Leyden Flag & Module-Graph Parity Rules**:
> 1. Heap and object-layout flags (`-Xms`, `-Xmx`, `-XX:+UseCompactObjectHeaders`) **must match** between `-XX:AOTCacheOutput=...` training and `-XX:AOTCache=...` runtime.
> 2. Passing `-XX:StartFlightRecording=...` at JVM startup implicitly adds `--add-modules jdk.jfr` (`jdk.module.addmods`), which invalidates an AOT cache trained without `jdk.jfr`. Attach JFR dynamically via `jcmd <pid> JFR.start` after boot (as `./scripts/run-performance-tests.sh --leyden` does), or pass `--add-modules jdk.jfr` during both training and runtime.

### 3. Benchmark Commands
```bash
# Startup TTFR, 200-request warmup burst, and RSS comparison (5 runs per config)
./scripts/benchmark-leyden.sh --runs 5

# Full Gatling sustained-load comparison with Leyden + Compact Object Headers
./scripts/run-performance-tests.sh --mode comparison --profile all --leyden
```

## Observed Benchmark Results (Java 25 Corretto `25.0.5.1+2-LTS`, `-Xms256m -Xmx256m`)

### Startup TTFR, Early-Window Warmup & Process RSS (`benchmark-leyden.sh --runs 5`)

#### Programmatic (`kestrel-example`)
| Configuration | TTFR `/hello` (med / mean ms) | TTFR JSON `/products/1` (med / mean ms) | 200-Req Burst (med ms) | Burst p99 (med ms) | RSS (med MB) |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `baseline` | `602.9` / `626.7` | `610.7` / `634.8` | `94.6` | `0.76` | `190.9` |
| `compact-headers` | `613.3` / `597.3` | `620.8` / `604.8` | `90.4` | `0.77` | `190.0` |
| `leyden-compact` | `278.0` / `404.0` (**-53.9%**) | `280.0` / `406.2` (**-54.2%**) | `88.1` | `0.89` | `145.0` (**-24.1%**) |

#### AOT (`kestrel-aot-example`)
| Configuration | TTFR `/hello` (med / mean ms) | TTFR JSON `/products/1` (med / mean ms) | 200-Req Burst (med ms) | Burst p99 (med ms) | RSS (med MB) |
| :--- | :--- | :--- | :--- | :--- | :--- |
| `baseline` | `572.2` / `578.7` | `579.3` / `585.6` | `101.9` | `0.75` | `200.2` |
| `compact-headers` | `593.5` / `593.0` | `600.5` / `599.9` | `89.4` | `0.74` | `196.6` |
| `leyden-compact` | `274.8` / `276.8` (**-52.0%**) | `276.9` / `278.9` (**-52.2%**) | `86.1` | `0.91` | `155.8` (**-22.2%**) |

### Sustained Gatling Load Comparison (`--mode comparison --profile all --leyden`)
With HTTP/1.1 keep-alive connection sharing enabled by default (`KestrelHttpProtocol`, overridable via `-Dgatling.shareConnections=false`) and client G1GC pause tuning (`-Xms1G -Xmx1G -XX:MaxGCPauseMillis=10 -XX:+AlwaysPreTouch` in `kestrel-performance-tests/pom.xml`):

| Profile | Metric | Programmatic (`--leyden`) | AOT (`--leyden`) |
| :--- | :--- | :--- | :--- |
| `string` | Mean / p95 / p99 (ms) | `1` / `2` / `5` | `1` / `2` / `5` |
| `string` | Mean RPS / Requests / Errors | `1,500.17` / `135,015` / `0` | `1,498.93` / `135,015` / `111` (client `connect failed` during macOS `somaxconn=128` burst) |
| `json` | Mean / p95 / p99 (ms) | `3` / `3` / `5` | `3` / `3` / `5` |
| `json` | Mean RPS / Requests / Errors | `781.38` / `62,510` / `0` | `781.38` / `62,510` / `0` |
| `staticfile` | Mean / p95 / p99 (ms) | `1` / `1` / `5` | `1` / `1` / `4` |
| `staticfile` | Mean RPS / Requests / Errors | `1,500.17` / `135,015` / `0` | `1,499.72` / `135,015` / `40` (client `connect failed` during macOS `somaxconn=128` burst) |

*Note: Enabling `.shareConnections()` reduced JFR `Virtual Threads Created` across the full 3-simulation run from `332,491` down to `874` (Programmatic) / `911` (AOT). On macOS, raise the kernel listen backlog from its default `128` (`sudo sysctl -w kern.ipc.somaxconn=1024`) to prevent client-side `Connection reset by peer (connect failed)` during open-model arrival bursts; see [`docs/performance-tuning-macos.md`](../performance-tuning-macos.md).*
