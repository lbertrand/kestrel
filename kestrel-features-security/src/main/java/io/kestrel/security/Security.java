package io.kestrel.security;

import java.util.Objects;
import java.util.Optional;

import io.kestrel.ExceptionMapper;
import io.kestrel.KestrelFilter;
import io.kestrel.ProblemDetail;

/** Programmatic entry points for Kestrel authentication filters and RFC 9457 exception mapping. */
public final class Security {

  private static final System.Logger LOGGER = System.getLogger(Security.class.getName());

  private Security() {}

  /**
   * Creates a {@link KestrelFilter} that runs {@code authenticator} and binds any resulting {@link
   * Principal} into {@link SecurityContext#CURRENT} for the remainder of the filter chain.
   *
   * @param authenticator Request authenticator.
   * @return Configured {@link KestrelFilter}.
   */
  public static KestrelFilter filter(Authenticator authenticator) {
    Objects.requireNonNull(authenticator, "authenticator must not be null");
    return (req, res, chain) -> {
      Optional<Principal> principal = authenticator.authenticate(req);
      if (principal.isPresent()) {
        SecurityContext.runAs(principal.get(), chain::next);
      } else {
        chain.next();
      }
    };
  }

  /**
   * Creates an {@link ExceptionMapper} converting {@link UnauthorizedException} (HTTP 401 with
   * {@code WWW-Authenticate: Bearer}) and {@link ForbiddenException} (HTTP 403) into generic RFC
   * 9457 {@link ProblemDetail} responses while logging failure details server-side.
   *
   * @return Security {@link ExceptionMapper}.
   */
  public static ExceptionMapper exceptionMapper() {
    return (throwable, req, res) -> {
      if (throwable instanceof UnauthorizedException unauthorized) {
        LOGGER.log(
            System.Logger.Level.DEBUG, "Authentication failed: {0}", unauthorized.getMessage());
        res.header("WWW-Authenticate", "Bearer");
        res.problem(ProblemDetail.unauthorized("Authentication required"));
        return true;
      }
      if (throwable instanceof ForbiddenException forbidden) {
        LOGGER.log(System.Logger.Level.DEBUG, "Authorization denied: {0}", forbidden.getMessage());
        res.problem(ProblemDetail.forbidden("Access denied"));
        return true;
      }
      return false;
    };
  }
}
