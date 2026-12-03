package io.kestrel.ratelimit;

import java.util.Optional;

import io.kestrel.security.Principal;
import io.kestrel.security.SecurityContext;

/**
 * Isolated lookup helper so {@code kestrel-features-security} remains an optional dependency at
 * runtime unless {@link RateLimitKey#PRINCIPAL} is used.
 */
final class SecurityPrincipalLookup {

  private SecurityPrincipalLookup() {}

  static Optional<String> currentSubject() {
    return SecurityContext.current().map(Principal::subject);
  }
}
