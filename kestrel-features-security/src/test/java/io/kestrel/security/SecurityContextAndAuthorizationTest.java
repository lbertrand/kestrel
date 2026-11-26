package io.kestrel.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class SecurityContextAndAuthorizationTest {

  @Test
  void scopedValueContextBindsAndCleansUpAutomatically() throws Exception {
    assertThat(SecurityContext.current()).isEmpty();
    assertThatThrownBy(SecurityContext::require)
        .isInstanceOf(UnauthorizedException.class)
        .hasMessage("Authentication required");

    Principal alice = Principal.builder("alice").role("ADMIN").permission("orders:*").build();
    String result = SecurityContext.callAs(alice, () -> SecurityContext.require().subject());
    assertThat(result).isEqualTo("alice");
    assertThat(SecurityContext.current()).isEmpty();

    SecurityContext.runAs(alice, () -> assertThat(SecurityContext.current()).contains(alice));
    assertThat(SecurityContext.current()).isEmpty();
  }

  @Test
  void authorizationHelpersEnforceRolesPermissionsAndConditions() {
    Principal user = Principal.builder("bob").role("USER").permission("orders:read").build();

    SecurityContext.runAs(
        user,
        () -> {
          assertThat(Authorization.requireAuthenticated()).isEqualTo(user);
          assertThatCode(() -> Authorization.require(true, "ok")).doesNotThrowAnyException();
          assertThatThrownBy(() -> Authorization.require(false, "Not owner"))
              .isInstanceOf(ForbiddenException.class)
              .hasMessage("Not owner");
          assertThatThrownBy(() -> Authorization.require(false, " "))
              .isInstanceOf(ForbiddenException.class)
              .hasMessage("Access denied");

          assertThatCode(() -> Authorization.requireAnyRole(user, "ADMIN", "USER"))
              .doesNotThrowAnyException();
          assertThatThrownBy(() -> Authorization.requireAnyRole(user, "ADMIN"))
              .isInstanceOf(ForbiddenException.class);
          assertThatThrownBy(() -> Authorization.requireAllRoles(user, "USER", "ADMIN"))
              .isInstanceOf(ForbiddenException.class);

          assertThatCode(
                  () -> Authorization.requireAnyPermission(user, "orders:read", "orders:write"))
              .doesNotThrowAnyException();
          assertThatThrownBy(() -> Authorization.requireAnyPermission(user, "orders:write"))
              .isInstanceOf(ForbiddenException.class);
          assertThatThrownBy(
                  () -> Authorization.requireAllPermissions(user, "orders:read", "orders:write"))
              .isInstanceOf(ForbiddenException.class);
        });
  }

  @Test
  void rolePermissionResolverExpandsStaticMapping() {
    RolePermissionResolver resolver =
        RolePermissionResolver.of(Map.of("ADMIN", Set.of("orders:*", "users:read")));
    assertThat(resolver.permissionsForRoles(Set.of("ADMIN")))
        .containsExactlyInAnyOrder("orders:*", "users:read");
    assertThat(resolver.permissionsForRoles(Set.of("UNKNOWN"))).isEmpty();
    assertThat(resolver.permissionsForRoles(Set.of())).isEmpty();
  }

  @Test
  void exceptionConstructorsPreserveCause() {
    IllegalStateException cause = new IllegalStateException("root");
    UnauthorizedException unauthorized = new UnauthorizedException("auth failed", cause);
    ForbiddenException forbidden = new ForbiddenException("denied", cause);
    assertThat(unauthorized.getMessage()).isEqualTo("auth failed");
    assertThat(unauthorized.getCause()).isSameAs(cause);
    assertThat(forbidden.getMessage()).isEqualTo("denied");
    assertThat(forbidden.getCause()).isSameAs(cause);
  }
}
