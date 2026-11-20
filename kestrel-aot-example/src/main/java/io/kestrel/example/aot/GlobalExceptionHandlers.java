package io.kestrel.example.aot;

import io.kestrel.aot.annotations.ExceptionHandler;
import io.kestrel.json.Json;

/** Global AOT exception handlers for the example application. */
public class GlobalExceptionHandlers {

  /** Maps {@link ProductNotFoundException} to HTTP 404 with a JSON {@link ErrorResponse}. */
  @ExceptionHandler(status = 404)
  @Json
  public ErrorResponse handleProductNotFound(ProductNotFoundException ex) {
    return new ErrorResponse(ex.getMessage());
  }
}
