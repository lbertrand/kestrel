package io.kestrel.example.aot;

/** Domain exception thrown when a requested product cannot be found. */
public class ProductNotFoundException extends RuntimeException {

  public ProductNotFoundException(long id) {
    super("Product " + id + " not found");
  }
}
