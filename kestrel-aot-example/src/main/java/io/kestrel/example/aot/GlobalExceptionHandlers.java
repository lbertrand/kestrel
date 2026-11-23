package io.kestrel.example.aot;

import io.kestrel.ProblemDetail;
import io.kestrel.aot.annotations.ExceptionHandler;
import io.kestrel.exception.EntityNotFoundException;
import io.kestrel.exception.KestrelConstraintException;
import io.kestrel.json.Json;

/** Global AOT exception handlers for the example application. */
public class GlobalExceptionHandlers {

  /** Maps {@link ProductNotFoundException} to HTTP 404 with a JSON {@link ErrorResponse}. */
  @ExceptionHandler(status = 404)
  @Json
  public ErrorResponse handleProductNotFound(ProductNotFoundException ex) {
    return new ErrorResponse(ex.getMessage());
  }

  /** Maps {@link EntityNotFoundException} to RFC 9457 {@link ProblemDetail}. */
  @ExceptionHandler
  public ProblemDetail handleEntityNotFound(EntityNotFoundException ex) {
    return ProblemDetail.notFound(ex.getMessage());
  }

  /** Maps {@link KestrelConstraintException} to RFC 9457 {@link ProblemDetail}. */
  @ExceptionHandler
  public ProblemDetail handleConstraint(KestrelConstraintException ex) {
    ProblemDetail base = ProblemDetail.badRequest(ex.getMessage());
    return ex.violations().isEmpty() ? base : base.withExtension("violations", ex.violations());
  }
}
