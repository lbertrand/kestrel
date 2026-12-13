package com.acme.orders.order;

import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.Bulkhead;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.httpclient.CircuitBreaker;
import io.kestrel.aot.httpclient.HttpClient;
import io.kestrel.aot.httpclient.Retry;
import io.kestrel.aot.httpclient.Timeout;
import io.kestrel.json.Json;

@HttpClient(configPrefix = "services.inventory")
@Json
@Retry(maxAttempts = 3, initialBackoff = "PT0.1S")
@CircuitBreaker(failureThreshold = 5, openDuration = "PT15S")
@Timeout("PT3S")
@Bulkhead(maxConcurrent = 16)
public interface InventoryClient {

  @Post("/inventory/{sku}/reserve")
  InventoryItemDto reserve(@PathParam("sku") String sku, @Body ReserveStockDto request);
}
