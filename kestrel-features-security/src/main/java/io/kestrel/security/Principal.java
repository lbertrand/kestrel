package io.kestrel.security;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * Immutable authenticated identity bound to {@link SecurityContext} for the duration of a request.
 *
 * @param subject Unique caller identifier (for example JWT {@code sub} claim).
 * @param roles Coarse-grained RBAC role names.
 * @param permissions Fine-grained permissions (supports {@code ':'}-segmented {@code *} wildcards).
 * @param claims Additional stringified token or identity attributes.
 */
public record Principal(
    String subject, Set<String> roles, Set<String> permissions, Map<String, String> claims) {

  /** Validates and defensively copies principal attributes. */
  public Principal {
    if (subject == null || subject.isBlank()) {
      throw new IllegalArgumentException("subject must not be null or blank");
    }
    subject = subject.trim();
    roles = roles == null ? Set.of() : Set.copyOf(roles);
    permissions = permissions == null ? Set.of() : Set.copyOf(permissions);
    claims = claims == null ? Map.of() : Map.copyOf(claims);
  }

  /**
   * Creates a {@link Principal} with only a subject identifier.
   *
   * @param subject Unique caller identifier.
   * @return A {@link Principal}.
   */
  public static Principal of(String subject) {
    return new Principal(subject, Set.of(), Set.of(), Map.of());
  }

  /**
   * Starts building a {@link Principal} for the given {@code subject}.
   *
   * @param subject Unique caller identifier.
   * @return A new {@link Builder}.
   */
  public static Builder builder(String subject) {
    return new Builder(subject);
  }

  /** Returns {@code true} if the caller has {@code role}. */
  public boolean hasRole(@Nullable String role) {
    return role != null && roles.contains(role);
  }

  /** Returns {@code true} if the caller has at least one of {@code requiredRoles}. */
  public boolean hasAnyRole(String... requiredRoles) {
    if (requiredRoles == null || requiredRoles.length == 0) {
      return false;
    }
    for (String role : requiredRoles) {
      if (hasRole(role)) {
        return true;
      }
    }
    return false;
  }

  /** Returns {@code true} if the caller has at least one of {@code requiredRoles}. */
  public boolean hasAnyRole(Collection<String> requiredRoles) {
    if (requiredRoles == null || requiredRoles.isEmpty()) {
      return false;
    }
    for (String role : requiredRoles) {
      if (hasRole(role)) {
        return true;
      }
    }
    return false;
  }

  /** Returns {@code true} if the caller has every role in {@code requiredRoles}. */
  public boolean hasAllRoles(String... requiredRoles) {
    if (requiredRoles == null || requiredRoles.length == 0) {
      return true;
    }
    for (String role : requiredRoles) {
      if (!hasRole(role)) {
        return false;
      }
    }
    return true;
  }

  /** Returns {@code true} if the caller has every role in {@code requiredRoles}. */
  public boolean hasAllRoles(Collection<String> requiredRoles) {
    if (requiredRoles == null || requiredRoles.isEmpty()) {
      return true;
    }
    for (String role : requiredRoles) {
      if (!hasRole(role)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Returns {@code true} if any granted permission satisfies {@code requiredPermission} (including
   * {@code ':'}-segmented {@code *} wildcards).
   */
  public boolean hasPermission(String requiredPermission) {
    if (requiredPermission == null || requiredPermission.isBlank()) {
      return false;
    }
    for (String granted : permissions) {
      if (PermissionMatcher.matches(granted, requiredPermission)) {
        return true;
      }
    }
    return false;
  }

  /** Returns {@code true} if any permission in {@code requiredPermissions} is granted. */
  public boolean hasAnyPermission(String... requiredPermissions) {
    if (requiredPermissions == null || requiredPermissions.length == 0) {
      return false;
    }
    for (String perm : requiredPermissions) {
      if (hasPermission(perm)) {
        return true;
      }
    }
    return false;
  }

  /** Returns {@code true} if any permission in {@code requiredPermissions} is granted. */
  public boolean hasAnyPermission(Collection<String> requiredPermissions) {
    if (requiredPermissions == null || requiredPermissions.isEmpty()) {
      return false;
    }
    for (String perm : requiredPermissions) {
      if (hasPermission(perm)) {
        return true;
      }
    }
    return false;
  }

  /** Returns {@code true} if every permission in {@code requiredPermissions} is granted. */
  public boolean hasAllPermissions(String... requiredPermissions) {
    if (requiredPermissions == null || requiredPermissions.length == 0) {
      return true;
    }
    for (String perm : requiredPermissions) {
      if (!hasPermission(perm)) {
        return false;
      }
    }
    return true;
  }

  /** Returns {@code true} if every permission in {@code requiredPermissions} is granted. */
  public boolean hasAllPermissions(Collection<String> requiredPermissions) {
    if (requiredPermissions == null || requiredPermissions.isEmpty()) {
      return true;
    }
    for (String perm : requiredPermissions) {
      if (!hasPermission(perm)) {
        return false;
      }
    }
    return true;
  }

  /** Returns the claim value for {@code name}, if present. */
  public Optional<String> claim(@Nullable String name) {
    return name == null ? Optional.empty() : Optional.ofNullable(claims.get(name));
  }

  /** Fluent builder for {@link Principal}. */
  public static final class Builder {

    private final String subject;
    private final Set<String> roles = new LinkedHashSet<>();
    private final Set<String> permissions = new LinkedHashSet<>();
    private final Map<String, String> claims = new LinkedHashMap<>();

    private Builder(String subject) {
      this.subject = subject;
    }

    /** Adds a role. */
    public Builder role(String role) {
      Objects.requireNonNull(role, "role must not be null");
      if (!role.isBlank()) {
        this.roles.add(role.trim());
      }
      return this;
    }

    /** Adds multiple roles. */
    public Builder roles(Collection<String> roles) {
      Objects.requireNonNull(roles, "roles must not be null");
      roles.forEach(this::role);
      return this;
    }

    /** Adds a permission. */
    public Builder permission(String permission) {
      Objects.requireNonNull(permission, "permission must not be null");
      if (!permission.isBlank()) {
        this.permissions.add(permission.trim());
      }
      return this;
    }

    /** Adds multiple permissions. */
    public Builder permissions(Collection<String> permissions) {
      Objects.requireNonNull(permissions, "permissions must not be null");
      permissions.forEach(this::permission);
      return this;
    }

    /** Adds a string claim. */
    public Builder claim(String key, String value) {
      Objects.requireNonNull(key, "claim key must not be null");
      Objects.requireNonNull(value, "claim value must not be null");
      this.claims.put(key, value);
      return this;
    }

    /** Adds multiple claims. */
    public Builder claims(Map<String, String> claims) {
      Objects.requireNonNull(claims, "claims must not be null");
      claims.forEach(this::claim);
      return this;
    }

    /** Builds the immutable {@link Principal}. */
    public Principal build() {
      return new Principal(subject, roles, permissions, claims);
    }
  }
}
