package com.acme.orders.order;

import io.kestrel.json.Json;

@Json
public record OrderResponse(long id, String sku, int quantity, String customerId, String status) {}
