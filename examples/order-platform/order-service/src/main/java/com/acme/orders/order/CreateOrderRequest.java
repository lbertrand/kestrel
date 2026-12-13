package com.acme.orders.order;

import io.kestrel.aot.validation.Min;
import io.kestrel.aot.validation.NotBlank;
import io.kestrel.json.Json;

@Json
public record CreateOrderRequest(@NotBlank String sku, @Min(1) int quantity) {}
