package io.kestrel.security;

import io.kestrel.KestrelRequest;

/**
 * Custom attribute-based or resource-ownership authorization policy evaluated for
 * {@code @Authorize}-guarded routes.
 */
@FunctionalInterface
public interface AuthorizationPolicy {

  /**
   * Evaluates whether {@code principal} is authorized to execute {@code request}.
   *
   * @param principal Authenticated caller.
   * @param request Incoming HTTP request.
   * @return {@code true} if access is allowed.
   */
  boolean isAllowed(Principal principal, KestrelRequest request);
}
