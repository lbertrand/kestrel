package com.acme.orders.inventory;

public final class InsufficientStockException extends RuntimeException {

  public InsufficientStockException(String sku, int requested) {
    super("Insufficient stock for SKU '" + sku + "' (requested " + requested + ")");
  }
}
