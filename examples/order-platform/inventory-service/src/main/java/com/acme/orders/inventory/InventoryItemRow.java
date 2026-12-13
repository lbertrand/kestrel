package com.acme.orders.inventory;

import io.kestrel.aot.jdbc.Id;
import io.kestrel.aot.jdbc.RowMapped;
import io.kestrel.aot.jdbc.Table;

@RowMapped
@Table("inventory_items")
public record InventoryItemRow(
    @Id(generated = true) long id, String sku, String name, int available) {}
