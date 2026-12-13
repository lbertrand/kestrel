package com.acme.orders.order;

import io.kestrel.aot.jdbc.Column;
import io.kestrel.aot.jdbc.Id;
import io.kestrel.aot.jdbc.RowMapped;
import io.kestrel.aot.jdbc.Table;

@RowMapped
@Table("orders")
public record OrderRow(
    @Id(generated = true) long id,
    String sku,
    int quantity,
    @Column("customer_id") String customerId,
    String status) {}
