package io.kestrel.aot.security;

/** Logical combination mode for {@link RolesAllowed} and {@link RequiresPermission}. */
public enum Match {
  /** Caller must satisfy at least one declared role or permission. */
  ANY,
  /** Caller must satisfy all declared roles or permissions. */
  ALL
}
