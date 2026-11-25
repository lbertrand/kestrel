package io.kestrel.jdbc;

import java.util.List;
import java.util.Optional;

/**
 * Base contract for single-table AOT CRUD repositories generated for {@code @Table}-annotated
 * {@code @RowMapped} records.
 *
 * @param <T> Record entity type.
 * @param <K> Primary key type.
 */
public interface CrudRepository<T, K> {

  /**
   * Finds an entity by primary key.
   *
   * @param id Primary key value.
   * @return Optional matching entity.
   */
  Optional<T> findById(K id);

  /**
   * Returns all entities ordered by primary key.
   *
   * @return All entities.
   */
  List<T> findAll();

  /**
   * Inserts an entity and returns the persisted record (including any generated key).
   *
   * @param entity Entity to insert.
   * @return Persisted entity.
   */
  T insert(T entity);

  /**
   * Updates an existing entity by its primary key.
   *
   * @param entity Entity with updated column values.
   * @return Number of affected rows.
   */
  int update(T entity);

  /**
   * Deletes an entity by primary key.
   *
   * @param id Primary key value.
   * @return Number of affected rows.
   */
  int deleteById(K id);

  /**
   * Checks whether an entity with the given primary key exists.
   *
   * @param id Primary key value.
   * @return {@code true} if a matching row exists.
   */
  boolean existsById(K id);

  /**
   * Counts total rows in the backing table.
   *
   * @return Row count.
   */
  long count();
}
