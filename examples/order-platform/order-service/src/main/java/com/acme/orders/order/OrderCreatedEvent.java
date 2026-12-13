package com.acme.orders.order;

import io.kestrel.json.Json;

@Json
public record OrderCreatedEvent(
    long orderId, String sku, int quantity, String customerId, String status) {}
