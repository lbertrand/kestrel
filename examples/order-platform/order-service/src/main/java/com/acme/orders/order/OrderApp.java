package com.acme.orders.order;

import static io.kestrel.Kestrel.run;

import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.config.ConfigSource;
import io.kestrel.aot.observability.Observe;
import io.kestrel.aot.openapi.OpenApi;
import io.kestrel.aot.openapi.OpenApiUiMode;
import io.kestrel.aot.outbox.OutboxRelay;

@Kestrel
@ConfigSource(classpath = "application.properties", optional = true)
@Observe(jsonLogging = true, accessLog = true)
@OpenApi(title = "Order Service API", version = "1.0.0", ui = OpenApiUiMode.SCALAR)
@OutboxRelay(pollInterval = "PT0.5S")
public class OrderApp {

  public static void main(String[] args) {
    run(args);
  }
}
