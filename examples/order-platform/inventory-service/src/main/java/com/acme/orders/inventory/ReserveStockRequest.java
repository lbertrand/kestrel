package com.acme.orders.inventory;

import io.kestrel.aot.validation.Min;
import io.kestrel.json.Json;

@Json
public record ReserveStockRequest(@Min(1) int quantity) {}
