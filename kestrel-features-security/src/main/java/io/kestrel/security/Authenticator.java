package io.kestrel.security;

import java.util.Optional;

import io.kestrel.KestrelRequest;

/**
 * Extracts and verifies caller credentials from an incoming {@link KestrelRequest}.
 *
 * <p>Implementations should return {@link Optional#empty()} when no credentials are present so
 * public routes remain accessible, and throw {@link UnauthorizedException} when credentials are
 * present but invalid.
 */
@FunctionalInterface
public interface Authenticator {

  /**
   * Authenticates the incoming request.
   *
   * @param request Incoming HTTP request.
   * @return Authenticated {@link Principal}, or {@link Optional#empty()} if anonymous.
   * @throws UnauthorizedException If credentials were provided but failed verification.
   */
  Optional<Principal> authenticate(KestrelRequest request);
}
