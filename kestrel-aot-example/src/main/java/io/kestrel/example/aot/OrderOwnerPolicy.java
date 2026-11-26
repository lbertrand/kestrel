package io.kestrel.example.aot;

import io.kestrel.KestrelRequest;
import io.kestrel.aot.annotations.Singleton;
import io.kestrel.security.AuthorizationPolicy;
import io.kestrel.security.Principal;

/** Example {@link AuthorizationPolicy} verifying path-owner or {@code ADMIN} access. */
@Singleton
public class OrderOwnerPolicy implements AuthorizationPolicy {

  @Override
  public boolean isAllowed(Principal principal, KestrelRequest request) {
    String owner = request.pathParam("owner").orElse("");
    return principal.hasRole("ADMIN") || principal.subject().equals(owner);
  }
}
