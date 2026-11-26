package io.kestrel.security;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Expands coarse-grained RBAC role names into fine-grained permissions. */
@FunctionalInterface
public interface RolePermissionResolver {

  /**
   * Resolves fine-grained permissions granted by {@code roles}.
   *
   * @param roles Caller role names.
   * @return Expanded permission strings.
   */
  Set<String> permissionsForRoles(Set<String> roles);

  /**
   * Creates an immutable static {@link RolePermissionResolver} from a role-to-permissions map.
   *
   * @param mapping Map from role name to granted permissions.
   * @return Immutable {@link RolePermissionResolver}.
   */
  static RolePermissionResolver of(Map<String, Set<String>> mapping) {
    Objects.requireNonNull(mapping, "mapping must not be null");
    Map<String, Set<String>> copy =
        mapping.entrySet().stream()
            .collect(
                java.util.stream.Collectors.toUnmodifiableMap(
                    Map.Entry::getKey, e -> Set.copyOf(e.getValue())));
    return roles -> {
      if (roles == null || roles.isEmpty()) {
        return Set.of();
      }
      Set<String> resolved = new LinkedHashSet<>();
      for (String role : roles) {
        Set<String> perms = copy.get(role);
        if (perms != null) {
          resolved.addAll(perms);
        }
      }
      return Set.copyOf(resolved);
    };
  }
}
