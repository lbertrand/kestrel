package io.kestrel.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class PermissionMatcherAndPrincipalTest {

  @Test
  void matchesExactAndWildcardPermissions() {
    assertThat(PermissionMatcher.matches("*", "orders:read")).isTrue();
    assertThat(PermissionMatcher.matches("orders:*", "orders:read")).isTrue();
    assertThat(PermissionMatcher.matches("orders:*", "orders:123:write")).isTrue();
    assertThat(PermissionMatcher.matches("orders:*", "users:read")).isFalse();
    assertThat(PermissionMatcher.matches("orders:*:read", "orders:123:read")).isTrue();
    assertThat(PermissionMatcher.matches("orders:*:read", "orders:123:write")).isFalse();
    assertThat(PermissionMatcher.matches("orders:*:read", "orders:read")).isFalse();
    assertThat(PermissionMatcher.matches("orders:read", "orders:write")).isFalse();
    assertThat(PermissionMatcher.matches(null, "orders:read")).isFalse();
    assertThat(PermissionMatcher.matches("*", " ")).isFalse();
  }

  @Test
  void principalBuilderAndRolePermissionChecksWork() {
    assertThatThrownBy(() -> Principal.of(" "))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("subject");

    Principal p =
        Principal.builder("alice")
            .role("ADMIN")
            .roles(List.of("AUDITOR", " "))
            .permission("orders:*")
            .permissions(List.of("billing:read"))
            .claim("tenant", "acme")
            .claims(Map.of("region", "eu"))
            .build();

    assertThat(p.subject()).isEqualTo("alice");
    assertThat(p.claim("tenant")).contains("acme");
    assertThat(p.claim(null)).isEmpty();
    assertThat(p.hasRole("ADMIN")).isTrue();
    assertThat(p.hasRole(null)).isFalse();
    assertThat(p.hasAnyRole("USER", "ADMIN")).isTrue();
    assertThat(p.hasAnyRole()).isFalse();
    assertThat(p.hasAnyRole(Set.of("ADMIN"))).isTrue();
    assertThat(p.hasAnyRole(Set.of())).isFalse();
    assertThat(p.hasAllRoles("ADMIN", "AUDITOR")).isTrue();
    assertThat(p.hasAllRoles("ADMIN", "OWNER")).isFalse();
    assertThat(p.hasAllRoles()).isTrue();
    assertThat(p.hasAllRoles(Set.of("ADMIN"))).isTrue();
    assertThat(p.hasAllRoles(Set.of())).isTrue();

    assertThat(p.hasPermission("orders:write")).isTrue();
    assertThat(p.hasPermission(" ")).isFalse();
    assertThat(p.hasAnyPermission("users:read", "billing:read")).isTrue();
    assertThat(p.hasAnyPermission()).isFalse();
    assertThat(p.hasAnyPermission(Set.of("orders:delete"))).isTrue();
    assertThat(p.hasAnyPermission(Set.of())).isFalse();
    assertThat(p.hasAllPermissions("orders:read", "billing:read")).isTrue();
    assertThat(p.hasAllPermissions("orders:read", "users:write")).isFalse();
    assertThat(p.hasAllPermissions()).isTrue();
    assertThat(p.hasAllPermissions(Set.of())).isTrue();
    assertThat(p.hasAllPermissions(Set.of("orders:read"))).isTrue();
    assertThat(p.hasAllPermissions(Set.of("users:read"))).isFalse();

    Principal minimal = Principal.of("bob");
    assertThat(minimal.roles()).isEmpty();
    assertThat(minimal.permissions()).isEmpty();
    assertThat(minimal.claims()).isEmpty();
    assertThat(minimal.hasAnyRole(Set.of("ADMIN"))).isFalse();
    assertThat(minimal.hasAllRoles(Set.of("ADMIN"))).isFalse();
    assertThat(minimal.hasAnyPermission(Set.of("x:y"))).isFalse();
    assertThat(minimal.hasAnyPermission(Set.of())).isFalse();
    assertThat(minimal.hasAllPermissions(Set.of())).isTrue();
    assertThat(minimal.hasAnyRole(Set.of())).isFalse();
    assertThat(minimal.hasAllRoles(Set.of())).isTrue();
  }
}
