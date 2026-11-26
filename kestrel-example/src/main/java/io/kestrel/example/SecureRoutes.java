package io.kestrel.example;

import java.util.Map;
import java.util.Set;

import io.kestrel.RouteProvider;
import io.kestrel.security.Authorization;
import io.kestrel.security.JwtAuthenticator;
import io.kestrel.security.Principal;
import io.kestrel.security.RolePermissionResolver;
import io.kestrel.security.SecurityContext;

/** Programmatic security routes mirroring {@code kestrel-aot-example} {@code SecureRoutes}. */
public final class SecureRoutes {

  /** Shared development HMAC secret for {@link ExampleApp} and {@link ExampleAppTest}. */
  public static final String DEV_JWT_SECRET = "kestrel-example-dev-secret-key-32b!";

  private SecureRoutes() {}

  public static JwtAuthenticator createAuthenticator() {
    return JwtAuthenticator.builder()
        .hmacSecret(DEV_JWT_SECRET)
        .rolePermissionResolver(
            RolePermissionResolver.of(
                Map.of(
                    "ADMIN", Set.of("orders:*"),
                    "VIEWER", Set.of("orders:read"))))
        .build();
  }

  public static RouteProvider routes() {
    return router -> {
      router.get(
          "/me",
          (req, res) -> {
            Principal principal = SecurityContext.require();
            res.ok(principal.subject());
          });
      router.get(
          "/admin",
          (req, res) -> {
            Principal principal = SecurityContext.require();
            Authorization.requireAnyRole(principal, "ADMIN");
            res.ok("admin:" + principal.subject());
          });
      router.get(
          "/orders",
          (req, res) -> {
            Principal principal = SecurityContext.require();
            Authorization.requireAllPermissions(principal, "orders:read");
            res.ok("orders-ok");
          });
      router.post(
          "/orders",
          (req, res) -> {
            Principal principal = SecurityContext.require();
            Authorization.requireAllPermissions(principal, "orders:write");
            res.ok("order-created");
          });
    };
  }
}
