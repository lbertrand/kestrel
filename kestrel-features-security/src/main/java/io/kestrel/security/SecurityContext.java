package io.kestrel.security;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;

/**
 * Per-request security context backed by Java 25 {@link ScopedValue} for safe virtual-thread
 * inheritance without {@link ThreadLocal} leakage.
 */
public final class SecurityContext {

  /** Scoped value holding the authenticated {@link Principal} for the active request scope. */
  public static final ScopedValue<Principal> CURRENT = ScopedValue.newInstance();

  private SecurityContext() {}

  /**
   * Returns the authenticated {@link Principal} bound to the current scope, if any.
   *
   * @return Optional {@link Principal}.
   */
  public static Optional<Principal> current() {
    return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
  }

  /**
   * Returns the authenticated {@link Principal} bound to the current scope, or throws {@link
   * UnauthorizedException} if unauthenticated.
   *
   * @return Active {@link Principal}.
   * @throws UnauthorizedException If no {@link Principal} is bound.
   */
  public static Principal require() {
    if (!CURRENT.isBound()) {
      throw new UnauthorizedException("Authentication required");
    }
    return CURRENT.get();
  }

  /**
   * Executes {@code action} with {@code principal} bound to {@link #CURRENT}.
   *
   * @param principal Authenticated principal.
   * @param action Action to execute.
   */
  public static void runAs(Principal principal, Runnable action) {
    Objects.requireNonNull(principal, "principal must not be null");
    Objects.requireNonNull(action, "action must not be null");
    ScopedValue.where(CURRENT, principal).run(action);
  }

  /**
   * Executes {@code callable} with {@code principal} bound to {@link #CURRENT}.
   *
   * @param principal Authenticated principal.
   * @param callable Operation to execute.
   * @param <R> Return type.
   * @return Operation result.
   * @throws Exception If {@code callable} throws.
   */
  public static <R> R callAs(Principal principal, Callable<R> callable) throws Exception {
    Objects.requireNonNull(principal, "principal must not be null");
    Objects.requireNonNull(callable, "callable must not be null");
    return ScopedValue.where(CURRENT, principal).call(callable::call);
  }
}
