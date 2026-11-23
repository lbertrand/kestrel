package io.kestrel.example.aot;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import io.kestrel.LifecycleComponent;
import io.kestrel.aot.annotations.Singleton;

/**
 * Compile-time wired singleton {@link ProductStore} implementing {@link LifecycleComponent} so
 * startup and shutdown are managed automatically without static globals or {@code ServiceLoader}.
 */
@Singleton
public class InMemoryProductStore implements ProductStore, LifecycleComponent {

  private final Map<Long, Product> products = new ConcurrentHashMap<>();
  private final AtomicLong idGenerator = new AtomicLong();

  /** Initializes the store with 10,000 products for benchmark readiness. */
  public InMemoryProductStore() {
    for (long i = 1; i <= 10000; i++) {
      products.put(i, new Product(i, "Product " + i, 10.0 + i));
    }
    idGenerator.set(10000);
  }

  @Override
  public void start() {}

  @Override
  public void stop(Duration timeout) {
    products.clear();
  }

  @Override
  public List<Product> findAll() {
    return new ArrayList<>(products.values());
  }

  @Override
  public Optional<Product> findById(long id) {
    return Optional.ofNullable(products.get(id));
  }

  @Override
  public Product create(String name, double price) {
    Product created = new Product(idGenerator.incrementAndGet(), name, price);
    products.put(created.id(), created);
    return created;
  }

  @Override
  public long nextId() {
    return idGenerator.incrementAndGet();
  }

  @Override
  public void save(Product product) {
    products.put(product.id(), product);
  }

  @Override
  public Optional<Product> update(long id, String name, double price) {
    if (!products.containsKey(id)) {
      return Optional.empty();
    }
    Product updated = new Product(id, name, price);
    products.put(id, updated);
    return Optional.of(updated);
  }

  @Override
  public boolean delete(long id) {
    return products.remove(id) != null;
  }

  @Override
  public int count() {
    return products.size();
  }

  @Override
  public void clear() {
    products.clear();
    idGenerator.set(0);
  }
}
