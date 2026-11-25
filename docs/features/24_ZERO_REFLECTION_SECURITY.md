# Feature: Zero-Reflection Security (JWT / RBAC & Fine-Grained Permissions)

## Vision
Deliver a library-agnostic, zero-reflection authentication and authorization layer built on Java 25 `ScopedValue`, standard JDK cryptography, and compile-time route guard generation—supporting JWT/JWKS bearer authentication, coarse-grained RBAC roles, fine-grained wildcard permissions, and type-safe resource policies.

## Technical Rationale
Production microservices need stateless JWT validation and declarative authorization without `ThreadLocal` leaks or reflection/SpEL expression parsing. Binding the authenticated `Principal` via `ScopedValue<Principal>` guarantees safe virtual-thread inheritance and automatic cleanup, while compiling `@Authenticated`, `@RolesAllowed`, `@RequiresPermission`, and `@Authorize` directly into `*_RouteProvider` lambdas produces zero-overhead `if` guards matching hand-written checks.

## Specification

### 1. Runtime Security Model (`kestrel-features-security`)
*   **`Principal` record**: `Principal(String subject, Set<String> roles, Set<String> permissions, Map<String, String> claims)` with `hasRole`, `hasAnyRole`, `hasAllRoles`, `hasPermission`, `hasAnyPermission`, `hasAllPermissions`.
*   **Wildcard Permissions (Enabled by Default)**: Segment-aware `:` matching where `*` grants all permissions and `orders:*` grants `orders:read` or `orders:write` (zero regex backtracking).
*   **`SecurityContext`**: Java 25 `ScopedValue<Principal>` wrapper (`current()`, `require()`, `callAs(Principal, Callable)`).
*   **`Authenticator` SPI & Built-in JWT/JWKS Verifier**:
    *   `Optional<Principal> authenticate(KestrelRequest request)`.
    *   Zero-reflection JWT verifier using `java.security` (`RS256`, `ES256`, `EdDSA`, `HS256`) validating `exp`, `nbf`, `iss`, `aud`, with JWKS fetching via `KestrelHttpClient`.
    *   Configurable claim extractors (`roles`, `permissions`, space-delimited `scope`/`scp`, nested `realm_access.roles`) and optional `RolePermissionResolver` expanding roles into fine-grained permissions.
*   **Authorization Exceptions**: `UnauthorizedException` (HTTP `401`) and `ForbiddenException` (HTTP `403`) mapped to RFC 9457 `ProblemDetail`, plus `Authorization.require(boolean condition, String reason)` for domain ownership checks.

### 2. Metadata & AOT Guards (`kestrel-aot-features-security-api` & `kestrel-aot-features-security`)
*   `@Authenticated` (class/method): requires an authenticated `Principal` (`401` otherwise).
*   `@RolesAllowed(String[] value, Match match = Match.ANY)`: defaults to `Match.ANY` (`403` if caller lacks required role).
*   `@RequiresPermission(String[] value, Match match = Match.ALL)`: defaults to `Match.ALL` (`403` if caller lacks required permissions).
*   `@Authorize(Class<? extends AuthorizationPolicy> value)`: delegates custom ABAC/tenant checks to a `@Singleton` `AuthorizationPolicy` bean (`boolean isAllowed(Principal, KestrelRequest)`).
*   `Principal` route parameter binding: injects `SecurityContext.require()` directly into controller methods.
*   All guards compose (class + method) at compile time inside `*_RouteProvider` in deterministic order: authentication $\rightarrow$ roles $\rightarrow$ permissions $\rightarrow$ policy bean.

### 3. Testing Ergonomics
*   `KestrelClientRequest.bearerToken(String)` in `kestrel-testing` and `@MockBean Authenticator` / `SecurityContext.callAs(...)` for fast slice tests without minting real RSA keys.

## Implementation Plan
1.  Create `kestrel-features-security` (`Principal`, `SecurityContext`, `Authenticator`, `JwtAuthenticator`, `RolePermissionResolver`, `AuthorizationPolicy`, `UnauthorizedException`, `ForbiddenException`).
2.  Create `kestrel-aot-features-security-api` (`@Authenticated`, `@RolesAllowed`, `@RequiresPermission`, `@Authorize`, `Match`).
3.  Create `kestrel-aot-features-security` (`SecurityAotExtension` emitting route guards, `Principal` binding, and `Authenticator` filter wiring).
4.  Add unit, compile-testing, and end-to-end integration tests across `kestrel-example` / `kestrel-aot-example`.
