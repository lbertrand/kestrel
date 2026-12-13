package com.acme.orders.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import io.kestrel.aot.testing.KestrelAotTest;
import io.kestrel.aot.testing.MockBean;
import io.kestrel.media.json.JsonCodec;
import io.kestrel.testing.KestrelClient;
import org.junit.jupiter.api.Test;

@KestrelAotTest
class OrderServiceSliceTest {

  private static final JsonCodec<CreateOrderRequest> CREATE_CODEC =
      JsonCodec.of(CreateOrderRequest.class);
  private static final JsonCodec<OrderResponse> ORDER_CODEC = JsonCodec.of(OrderResponse.class);

  private static final AtomicInteger RESERVE_CALLS = new AtomicInteger();
  private static final CopyOnWriteArrayList<String> RESERVED_SKUS = new CopyOnWriteArrayList<>();

  @MockBean
  InventoryClient inventoryClient =
      (sku, req) -> {
        RESERVE_CALLS.incrementAndGet();
        RESERVED_SKUS.add(sku);
        return new InventoryItemDto(sku, "Mock Item", 50 - req.quantity());
      };

  @Test
  void enforcesJwtAuthIdempotentOrderCreationAndReadsBack(KestrelClient client) throws Exception {
    RESERVE_CALLS.set(0);
    RESERVED_SKUS.clear();

    client
        .post("/orders")
        .body(new CreateOrderRequest("WIDGET-1", 2), CREATE_CODEC)
        .exchange()
        .expectStatus(401);

    String viewerJwt = signHs256("viewer-1", "VIEWER");
    client
        .post("/orders")
        .bearerToken(viewerJwt)
        .header("Idempotency-Key", "k-forbid")
        .body(new CreateOrderRequest("WIDGET-1", 2), CREATE_CODEC)
        .exchange()
        .expectStatus(403);

    String customerJwt = signHs256("cust-42", "CUSTOMER");
    OrderResponse created =
        client
            .post("/orders")
            .bearerToken(customerJwt)
            .header("Idempotency-Key", "idem-order-1")
            .body(new CreateOrderRequest("WIDGET-1", 3), CREATE_CODEC)
            .exchange()
            .expectStatus(201)
            .expectBody(ORDER_CODEC)
            .get();
    assertThat(created.sku()).isEqualTo("WIDGET-1");
    assertThat(created.quantity()).isEqualTo(3);
    assertThat(created.customerId()).isEqualTo("cust-42");
    assertThat(RESERVE_CALLS.get()).isEqualTo(1);

    OrderResponse replayed =
        client
            .post("/orders")
            .bearerToken(customerJwt)
            .header("Idempotency-Key", "idem-order-1")
            .body(new CreateOrderRequest("WIDGET-1", 3), CREATE_CODEC)
            .exchange()
            .expectStatus(201)
            .expectHeader("Idempotency-Replayed", "true")
            .expectBody(ORDER_CODEC)
            .get();
    assertThat(replayed.id()).isEqualTo(created.id());
    assertThat(RESERVE_CALLS.get()).isEqualTo(1);

    OrderResponse fetched =
        client
            .get("/orders/" + created.id())
            .bearerToken(customerJwt)
            .exchange()
            .expectStatus(200)
            .expectBody(ORDER_CODEC)
            .get();
    assertThat(fetched).isEqualTo(created);
    assertThat(RESERVED_SKUS).containsExactly("WIDGET-1");
  }

  private static String signHs256(String sub, String role) throws Exception {
    Base64.Encoder enc = Base64.getUrlEncoder().withoutPadding();
    String header = enc.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
    long exp = Instant.now().getEpochSecond() + 300;
    String payloadJson =
        "{\"sub\":\"" + sub + "\",\"roles\":[\"" + role + "\"],\"exp\":" + exp + "}";
    String payload = enc.encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
    String signingInput = header + "." + payload;
    Mac mac = Mac.getInstance("HmacSHA256");
    mac.init(
        new SecretKeySpec(
            OrderInfraFactory.DEFAULT_JWT_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
    String sig = enc.encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.UTF_8)));
    return signingInput + "." + sig;
  }
}
