package com.acme.orders.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import io.kestrel.aot.testing.KestrelAotTest;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.testing.KestrelClient;
import org.junit.jupiter.api.Test;

@KestrelAotTest
class InventoryServiceTest {

  private static final JsonCodec<InventoryItemResponse> ITEM_CODEC =
      JsonCodec.of(InventoryItemResponse.class);
  private static final JsonCodec<ReserveStockRequest> RESERVE_CODEC =
      JsonCodec.of(ReserveStockRequest.class);

  @Test
  void servesSeededStockReservesAtomicallyAndExposesHealthAndOpenApi(KestrelClient client) {
    InventoryItemResponse widget =
        client.get("/inventory/WIDGET-1").exchange().expectStatus(200).expectBody(ITEM_CODEC).get();
    assertThat(widget.available()).isEqualTo(50);

    InventoryItemResponse reserved =
        client
            .post("/inventory/WIDGET-1/reserve")
            .body(new ReserveStockRequest(5), RESERVE_CODEC)
            .exchange()
            .expectStatus(201)
            .expectBody(ITEM_CODEC)
            .get();
    assertThat(reserved.available()).isEqualTo(45);

    client
        .post("/inventory/WIDGET-1/reserve")
        .body(new ReserveStockRequest(999), RESERVE_CODEC)
        .exchange()
        .expectProblemDetail(409)
        .hasTitle("Insufficient Stock");

    client
        .post("/inventory/WIDGET-1/reserve")
        .body(new ReserveStockRequest(0), RESERVE_CODEC)
        .exchange()
        .expectStatus(400);

    client.get("/observe/health/ready").exchange().expectStatus(200);
    String openApi = client.get("/openapi.json").exchange().expectStatus(200).expectBody().get();
    assertThat(openApi).contains("Inventory Service API").contains("/inventory/{sku}/reserve");
  }
}
