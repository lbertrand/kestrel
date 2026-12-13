package com.acme.orders.order;

import java.util.List;
import java.util.Optional;

import io.kestrel.aot.jdbc.Insert;
import io.kestrel.aot.jdbc.Query;
import io.kestrel.aot.jdbc.Repository;
import io.kestrel.jdbc.CrudRepository;

@Repository
public interface OrderRepository extends CrudRepository<OrderRow, Long> {

  @Query("SELECT id, sku, quantity, customer_id, status FROM orders ORDER BY id DESC")
  List<OrderRow> listAll();

  @Query("SELECT id, sku, quantity, customer_id, status FROM orders WHERE id = :id")
  Optional<OrderRow> findOrder(long id);

  @Insert(
      "INSERT INTO orders (sku, quantity, customer_id, status) VALUES (:sku, :quantity, :customerId, :status)")
  long insertOrder(String sku, int quantity, String customerId, String status);
}
