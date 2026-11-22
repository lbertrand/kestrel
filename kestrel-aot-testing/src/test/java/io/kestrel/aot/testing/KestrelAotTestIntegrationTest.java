package io.kestrel.aot.testing;

import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

@KestrelAotTest
class KestrelAotTestIntegrationTest {

  @Test
  void dummyRouteRespondsViaKestrelAotTestMetaAnnotation(KestrelClient client) {
    client.get("/dummy").exchange().expectStatus(200).expectBody().isEqualTo("dummy");
  }
}
