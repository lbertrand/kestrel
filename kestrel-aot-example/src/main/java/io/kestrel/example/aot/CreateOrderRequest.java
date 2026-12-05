package io.kestrel.example.aot;

import io.kestrel.aot.validation.NotBlank;
import io.kestrel.json.Json;

/** Validated request payload for creating an idempotent order with outbox event emission. */
@Json
public record CreateOrderRequest(@NotBlank String orderId, @NotBlank String item) {}
