package com.acme.orders.order;

import io.kestrel.json.Json;

@Json
public record InventoryItemDto(String sku, String name, int available) {}
