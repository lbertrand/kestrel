package com.acme.orders.inventory;

import static io.kestrel.Kestrel.run;

import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.cache.CacheSpec;
import io.kestrel.aot.config.ConfigSource;
import io.kestrel.aot.observability.Observe;
import io.kestrel.aot.openapi.OpenApi;
import io.kestrel.aot.openapi.OpenApiUiMode;

@Kestrel
@ConfigSource(classpath = "application.properties", optional = true)
@Observe(jsonLogging = true, accessLog = true)
@OpenApi(title = "Inventory Service API", version = "1.0.0", ui = OpenApiUiMode.SCALAR)
@CacheSpec(
    name = "sku-cache",
    maxSize = 256,
    ttl = "PT2M",
    keyType = String.class,
    valueType = InventoryItemResponse.class)
public class InventoryApp {

  public static void main(String[] args) {
    run(args);
  }
}
