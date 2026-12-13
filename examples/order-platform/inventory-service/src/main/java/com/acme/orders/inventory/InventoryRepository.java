package com.acme.orders.inventory;

import java.util.List;
import java.util.Optional;

import io.kestrel.aot.jdbc.Query;
import io.kestrel.aot.jdbc.Repository;
import io.kestrel.aot.jdbc.Update;
import io.kestrel.jdbc.CrudRepository;

@Repository
public interface InventoryRepository extends CrudRepository<InventoryItemRow, Long> {

  @Query("SELECT id, sku, name, available FROM inventory_items ORDER BY sku")
  List<InventoryItemRow> listAll();

  @Query("SELECT id, sku, name, available FROM inventory_items WHERE sku = :sku")
  Optional<InventoryItemRow> findBySku(String sku);

  @Update(
      "UPDATE inventory_items SET available = available - :qty WHERE sku = :sku AND available >= :qty")
  int reserveStock(String sku, int qty);
}
