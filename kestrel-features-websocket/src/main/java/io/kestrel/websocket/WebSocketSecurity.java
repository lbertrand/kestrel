package io.kestrel.websocket;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

import io.kestrel.security.Principal;
import io.kestrel.security.SecurityContext;
import io.kestrel.security.UnauthorizedException;

/**
 * Optional integration bridge binding {@code kestrel-features-security} {@link Principal}
 * credentials from a WebSocket upgrade handshake into Java 25 {@link SecurityContext#CURRENT}.
 */
public final class WebSocketSecurity {

  private WebSocketSecurity() {}

  /**
   * Creates a {@link WebSocketUpgradeHandler} that authenticates the upgrade handshake and binds
   * any resulting {@link Principal} via {@link SecurityContext#runAs(Principal, Runnable)} for all
   * subsequent session callbacks (permitting unauthenticated upgrades when empty).
   *
   * @param authenticator Handshake authenticator (throw {@link RuntimeException} to reject
   *     upgrade).
   * @return A {@link WebSocketUpgradeHandler} binding authenticated principals.
   */
  public static WebSocketUpgradeHandler authenticate(
      Function<WebSocketHandshake, Optional<Principal>> authenticator) {
    Objects.requireNonNull(authenticator, "authenticator must not be null");
    return handshake -> {
      Optional<Principal> principal = authenticator.apply(handshake);
      if (principal.isEmpty()) {
        return action -> action;
      }
      Principal resolved = principal.get();
      return action -> () -> SecurityContext.runAs(resolved, action);
    };
  }

  /**
   * Creates a fail-closed {@link WebSocketUpgradeHandler} requiring {@code authenticator} to return
   * a present {@link Principal}, throwing {@link UnauthorizedException} otherwise.
   *
   * @param authenticator Handshake authenticator.
   * @return A fail-closed {@link WebSocketUpgradeHandler}.
   */
  public static WebSocketUpgradeHandler requireAuthenticated(
      Function<WebSocketHandshake, Optional<Principal>> authenticator) {
    Objects.requireNonNull(authenticator, "authenticator must not be null");
    return handshake -> {
      Principal resolved =
          authenticator
              .apply(handshake)
              .orElseThrow(() -> new UnauthorizedException("WebSocket authentication required"));
      return action -> () -> SecurityContext.runAs(resolved, action);
    };
  }
}
