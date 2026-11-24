# Feature: GraalVM Native Image Hardening (Optional Tier 2)

## Vision
Provide optional **GraalVM Native Image** support as Kestrel's Tier-2 deployment target for scale-to-zero and ultra-low-RSS serverless workloads, while keeping HotSpot + Project Leyden as the default Tier-1 production target.

## Technical Rationale
Because Kestrel compiles routes, validation, config readers, exception mappers, bean wiring, and JSON codecs (via Avaje JsonB) directly at build time with zero runtime reflection, user application code requires virtually no `reflect-config.json`. Remaining native-image reachability configuration is strictly scoped to underlying **Helidon Níma** and JDK/library internals (resources, JNI/net/logging).

## Specification

### 1. Native Build Profile (`native`)
*   Optional Maven `native` profile (using `org.graalvm.buildtools:native-maven-plugin`) enabled explicitly (`-Pnative`) for `kestrel-aot-example` (and reusable by user apps).
*   Does **not** run in standard `./mvnw clean verify` unless `-Pnative` is requested and GraalVM `native-image` is installed.

### 2. Scoped Reachability Metadata
*   Verify via GraalVM Tracing Agent or native compilation that Kestrel DTOs, `@Singleton`s, `@Path` controllers, and `*_RouteProvider`s require **zero** user reflection metadata.
*   Bundle any minimal `META-INF/native-image/` resource/reflect metadata strictly required by Helidon Níma, static file classpath resources, or YAML/config parsing.

### 3. Native Smoke Verification
*   Start the compiled native binary, verify sub-100ms startup, and exercise `/hello`, `/products` JSON round-trip, `/observe/health`, `/observe/metrics`, and validation `ProblemDetail` responses.

## Implementation Plan
1.  **Native Profile**: Configure optional `-Pnative` Maven profile in `pom.xml` / `kestrel-aot-example/pom.xml`.
2.  **Reachability Metadata Audit**: Compile `kestrel-aot-example` with GraalVM `native-image`, resolve any Helidon/Net/Resource missing metadata, and confirm zero user-type reflection entries.
3.  **Verification**: Run automated HTTP smoke tests against the native binary and compare startup time & RSS against Baseline HotSpot and Project Leyden.
