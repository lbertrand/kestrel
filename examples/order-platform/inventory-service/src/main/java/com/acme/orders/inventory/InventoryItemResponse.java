package com.acme.orders.inventory;

import io.kestrel.json.Json;

@Json
public record InventoryItemResponse(String sku, String name, int available) {}
