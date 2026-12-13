package io.kestrel;

import java.util.NoSuchElementException;

import io.kestrel.concurrency.BulkheadFullException;
import io.kestrel.exception.EntityNotFoundException;
import io.kestrel.exception.KestrelConstraintException;
import io.kestrel.exception.MediaMappingException;
import io.kestrel.exception.PayloadTooLargeException;

import org.jspecify.annotations.Nullable;

/**
 * {@link ExceptionMapper} converting standard Kestrel exceptions into RFC 9457 {@link
 * ProblemDetail} responses ({@code application/problem+json}).
 *
 * <p>{@link #defaults()} is registered automatically as the default fallback mapper after scoped
 * and global user mappers; {@link #withInternalErrorFallback()} remains opt-in for catching all
 * otherwise unhandled {@link Throwable}s as generic HTTP 500 {@link ProblemDetail} responses.
 */
public final class ProblemDetailMapper implements ExceptionMapper {

  private final boolean fallbackToInternalError;

  private ProblemDetailMapper(boolean fallbackToInternalError) {
    this.fallbackToInternalError = fallbackToInternalError;
  }

  /**
   * Creates a {@link ProblemDetailMapper} handling standard Kestrel domain and request-mapping
   * exceptions ({@link KestrelConstraintException}, {@link EntityNotFoundException}, {@link
   * MediaMappingException}, {@link IllegalArgumentException}, and {@link NoSuchElementException}),
   * leaving all other exceptions unhandled.
   *
   * @return A default {@link ProblemDetailMapper}.
   */
  public static ProblemDetailMapper defaults() {
    return new ProblemDetailMapper(false);
  }

  /**
   * Returns a copy that also maps any otherwise unhandled {@link Throwable} to a generic HTTP 500
   * {@link ProblemDetail} without leaking internal exception messages.
   *
   * @return A new {@link ProblemDetailMapper} with 500 fallback enabled.
   */
  public ProblemDetailMapper withInternalErrorFallback() {
    return new ProblemDetailMapper(true);
  }

  @Override
  public boolean handle(Throwable throwable, KestrelRequest request, KestrelResponse response) {
    if (throwable == null) {
      return false;
    }
    ProblemDetail problem = mapException(throwable);
    if (problem == null) {
      return false;
    }
    response.problem(problem);
    return true;
  }

  private @Nullable ProblemDetail mapException(Throwable throwable) {
    return switch (throwable) {
      case KestrelConstraintException ex -> mapConstraint(ex);
      case EntityNotFoundException ex -> ProblemDetail.notFound(ex.getMessage());
      case BulkheadFullException ex -> ProblemDetail.serviceUnavailable(ex.getMessage());
      case PayloadTooLargeException ex -> ProblemDetail.payloadTooLarge(ex.getMessage());
      case MediaMappingException ex ->
          ex.isClientError()
              ? ProblemDetail.of(400, "Invalid Request Body", ex.getMessage())
              : ProblemDetail.internalServerError("Failed to write response");
      case IllegalArgumentException ex -> ProblemDetail.badRequest(ex.getMessage());
      case NoSuchElementException ex -> ProblemDetail.badRequest(ex.getMessage());
      default ->
          fallbackToInternalError
              ? ProblemDetail.internalServerError("An unexpected error occurred")
              : null;
    };
  }

  private static ProblemDetail mapConstraint(KestrelConstraintException ex) {
    ProblemDetail base = ProblemDetail.badRequest(ex.getMessage());
    return ex.violations().isEmpty() ? base : base.withExtension("violations", ex.violations());
  }
}
