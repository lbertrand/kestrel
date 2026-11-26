package io.kestrel.security;

import java.util.Objects;

/** Programmatic authorization assertion helpers throwing {@link ForbiddenException} (HTTP 403). */
public final class Authorization {

  private Authorization() {}

  /**
   * Asserts that {@code condition} holds, throwing {@link ForbiddenException} with {@code reason}
   * otherwise.
   */
  public static void require(boolean condition, String reason) {
    if (!condition) {
      throw new ForbiddenException(reason == null || reason.isBlank() ? "Access denied" : reason);
    }
  }

  /** Returns the active {@link Principal} or throws {@link UnauthorizedException}. */
  public static Principal requireAuthenticated() {
    return SecurityContext.require();
  }

  /** Verifies that {@code principal} holds at least one of {@code roles}. */
  public static void requireAnyRole(Principal principal, String... roles) {
    Objects.requireNonNull(principal, "principal must not be null");
    if (!principal.hasAnyRole(roles)) {
      throw new ForbiddenException("Missing required role");
    }
  }

  /** Verifies that {@code principal} holds all of {@code roles}. */
  public static void requireAllRoles(Principal principal, String... roles) {
    Objects.requireNonNull(principal, "principal must not be null");
    if (!principal.hasAllRoles(roles)) {
      throw new ForbiddenException("Missing required roles");
    }
  }

  /** Verifies that {@code principal} holds at least one of {@code permissions}. */
  public static void requireAnyPermission(Principal principal, String... permissions) {
    Objects.requireNonNull(principal, "principal must not be null");
    if (!principal.hasAnyPermission(permissions)) {
      throw new ForbiddenException("Missing required permission");
    }
  }

  /** Verifies that {@code principal} holds all of {@code permissions}. */
  public static void requireAllPermissions(Principal principal, String... permissions) {
    Objects.requireNonNull(principal, "principal must not be null");
    if (!principal.hasAllPermissions(permissions)) {
      throw new ForbiddenException("Missing required permissions");
    }
  }
}
