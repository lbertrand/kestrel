package com.acme.orders.inventory;

import io.kestrel.ProblemDetail;
import io.kestrel.aot.annotations.ExceptionHandler;
import io.kestrel.exception.KestrelConstraintException;

public class InventoryExceptionHandler {

  @ExceptionHandler
  public ProblemDetail handleInsufficientStock(InsufficientStockException ex) {
    return ProblemDetail.of(409, "Insufficient Stock", ex.getMessage());
  }

  @ExceptionHandler
  public ProblemDetail handleConstraint(KestrelConstraintException ex) {
    return ProblemDetail.of(400, "Validation Failed", ex.getMessage());
  }
}
