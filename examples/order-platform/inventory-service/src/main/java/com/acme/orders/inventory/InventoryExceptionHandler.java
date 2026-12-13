package com.acme.orders.inventory;

import io.kestrel.ProblemDetail;
import io.kestrel.aot.annotations.ExceptionHandler;

public class InventoryExceptionHandler {

  @ExceptionHandler
  public ProblemDetail handleInsufficientStock(InsufficientStockException ex) {
    return ProblemDetail.of(409, "Insufficient Stock", ex.getMessage());
  }
}
