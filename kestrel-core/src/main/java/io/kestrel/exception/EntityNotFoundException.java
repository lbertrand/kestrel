package io.kestrel.exception;

/** Standard domain exception mapped to HTTP 404 (Not Found) in RFC 9457 Problem Details. */
public class EntityNotFoundException extends RuntimeException {

  /**
   * Creates an {@link EntityNotFoundException} with a detail message.
   *
   * @param message Detail message describing the missing entity.
   */
  public EntityNotFoundException(String message) {
    super(message);
  }

  /**
   * Creates an {@link EntityNotFoundException} formatted for an entity name and identifier.
   *
   * @param entityName The entity type name (e.g., {@code "Product"}).
   * @param id The missing entity identifier.
   */
  public EntityNotFoundException(String entityName, Object id) {
    super(entityName + " not found: " + id);
  }
}
