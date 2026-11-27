# Feature: Zero-Reflection OpenAPI 3.1

## Vision
Provide first-class **OpenAPI 3.1** specification generation and serving across both programmatic and AOT modes with **zero runtime reflection**, **zero third-party OpenAPI/YAML/JSON runtime dependencies**, pre-rendered immutable spec payloads, and optional lightweight CDN UI endpoints (`SWAGGER_UI` / `SCALAR`).

## Technical Rationale
1. **Zero Runtime Overhead**: Instead of scanning annotations or reflecting over DTOs at server startup, Kestrel's AOT processor analyzes routes, parameters, validation constraints, security annotations, and DTO schemas at compile time and writes pre-rendered `META-INF/kestrel/openapi.json` and `META-INF/kestrel/openapi.yaml` resources directly into the compiled artifact.
2. **Pre-Rendered Binary Payloads**: Both `OpenApi.of(OpenApiDocument)` (programmatic) and `OpenApi.fromClasspath(...)` (AOT) hold pre-encoded immutable UTF-8 `byte[]` payloads and write directly to the HTTP `OutputStream`, eliminating per-request serialization and allocation on hot paths.
3. **Zero Cross-Feature Coupling**: `kestrel-aot-features-openapi` inspects `@Json`, `@Valid` / JSR-380 constraints, and `@Authenticated` / `@RolesAllowed` / `@RequiresPermission` / `@Authorize` via `javax.lang.model` `AnnotationMirror` FQNs, keeping all feature AOT modules decoupled.
4. **Triple-Module Symmetry**: Clean separation across `kestrel-features-openapi` (runtime), `kestrel-aot-features-openapi-api` (annotations), and `kestrel-aot-features-openapi` (AOT extension).

## Specification
* **Runtime (`kestrel-features-openapi` / `io.kestrel.openapi`)**:
  * Immutable value model: `OpenApiDocument`, `OpenApiInfo`, `OpenApiServer`, `OpenApiOperation`, `OpenApiParameter` (`PATH`, `QUERY`, `HEADER`, `COOKIE`), `OpenApiRequestBody`, `OpenApiResponse`, `OpenApiSchema` (JSON Schema 2020-12 / OpenAPI 3.1), `OpenApiSecurityScheme`, and `OpenApiUi` (`NONE`, `SWAGGER_UI`, `SCALAR`).
  * Pure, deterministic `OpenApiJsonRenderer` and `OpenApiYamlRenderer` with strict RFC 8259 / YAML 1.2 escaping.
  * `OpenApi implements RouteProvider`: `OpenApi.of(OpenApiDocument)`, `OpenApi.fromPreRendered(title, json, yaml)`, `OpenApi.fromClasspath(jsonPath, yamlPath, title)` with immutable `.jsonPath(...)`, `.yamlPath(...)`, `.ui(...)`, `.uiPath(...)` serving `/openapi.json`, `/openapi.yaml`, and optional HTML UI.
* **AOT API (`kestrel-aot-features-openapi-api` / `io.kestrel.aot.openapi`)**:
  * Source-retained metadata annotations: `@OpenApi` (with `OpenApiUiMode`), `@Operation`, `@ApiResponse` (`@ApiResponses`), `@Tag`, and `@Schema`.
* **AOT Processor (`kestrel-aot-features-openapi` / `io.kestrel.aot.features.openapi`)**:
  * `OpenApiAotExtension` validates `@OpenApi` on `@Kestrel`, generates `META-INF/kestrel/openapi.json` and `META-INF/kestrel/openapi.yaml` via `OpenApiRouteAnalyzer` + `OpenApiSchemaExtractor`, and contributes `builder.routes(OpenApi.fromClasspath(...))` directly to `<App>_AotApplication`.

## Implementation Plan
1. Document Phase 28 in `docs/features/28_ZERO_REFLECTION_OPENAPI.md`.
2. Build `kestrel-features-openapi` with immutable OpenAPI 3.1 model, JSON/YAML renderers, `OpenApi` route provider, and unit + live route tests.
3. Build `kestrel-aot-features-openapi-api` with `@NullMarked` metadata annotations.
4. Build `kestrel-aot-features-openapi` with compile-time route/schema/security/validation extraction, resource generation, and compile-testing suite.
5. Wire into root `pom.xml`, `kestrel-bom`, `kestrel-aot-processors`, `.github/workflows/ci.yml`, `kestrel-architecture-tests`, `kestrel-example`, and `kestrel-aot-example`.
6. Verify all 47 modules pass `./mvnw spotless:apply clean verify` and `kestrel-features-openapi` achieves `>= 85%` Pitest mutation coverage.
