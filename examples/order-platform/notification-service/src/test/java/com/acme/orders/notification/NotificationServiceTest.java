package com.acme.orders.notification;

import static org.assertj.core.api.Assertions.assertThat;

import io.kestrel.Kestrel;
import io.kestrel.testing.KestrelAppProvider;
import io.kestrel.testing.KestrelClient;
import io.kestrel.testing.KestrelTest;
import org.junit.jupiter.api.Test;

@KestrelTest(provider = NotificationServiceTest.Provider.class)
class NotificationServiceTest {

  public static final class Provider implements KestrelAppProvider {
    @Override
    public Kestrel createApp() {
      return NotificationApp.app();
    }
  }

  @Test
  void servesDashboardStoresAndBroadcastsTestNotificationsAndExposesConfigAndHealth(
      KestrelClient client) {
    String html = client.get("/index.html").exchange().expectStatus(200).expectBody().get();
    assertThat(html).contains("Kestrel Live Order Notifications");

    String banner = client.get("/config").exchange().expectStatus(200).expectBody().get();
    assertThat(banner).contains("Live Order Feed");

    OrderNotification sent = new OrderNotification(42L, "WIDGET-1", 3, "cust-42", "CONFIRMED");
    OrderNotification ack =
        client
            .post("/notifications/test")
            .body(sent, OrderNotification.CODEC)
            .exchange()
            .expectStatus(202)
            .expectBody(OrderNotification.CODEC)
            .get();
    assertThat(ack).isEqualTo(sent);

    String listJson = client.get("/notifications").exchange().expectStatus(200).expectBody().get();
    assertThat(listJson).contains("WIDGET-1").contains("cust-42");

    client.get("/observe/health/ready").exchange().expectStatus(200);
  }
}
