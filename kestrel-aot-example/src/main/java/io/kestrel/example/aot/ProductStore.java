package io.kestrel.example.aot;

import java.util.List;
import java.util.Optional;

/** Persistence contract for the AOT example product catalog. */
public interface ProductStore {

  List<Product> findAll();

  Optional<Product> findById(long id);

  Product create(String name, double price);

  long nextId();

  void save(Product product);

  Optional<Product> update(long id, String name, double price);

  boolean delete(long id);

  int count();

  void clear();
}
