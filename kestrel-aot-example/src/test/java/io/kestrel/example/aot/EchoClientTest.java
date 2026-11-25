package io.kestrel.example.aot;

import static org.assertj.core.api.Assertions.assertThat;

import io.kestrel.aot.testing.KestrelAotTest;
import io.kestrel.aot.testing.MockBean;
import io.kestrel.httpclient.KestrelHttpClient;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Test;

@KestrelAotTest(controllers = InspectRoutes.class)
class EchoClientTest {

  @MockBean EchoClient mockedEchoClient = name -> "mocked:" + name;

  @Test
  void declarativeHttpClientWorksLiveAndSupportsMockBean(KestrelClient client) throws Exception {
    client
        .get("/inspect/proxy")
        .header("X-Client", "slice")
        .exchange()
        .expectStatus(200)
        .expectBody()
        .isEqualTo("mocked:slice");

    int port = client.get("/inspect").uri().getPort();
    try (var httpClient =
        KestrelHttpClient.create(
            KestrelHttpClient.builder().baseUrl("http://127.0.0.1:" + port).build())) {
      EchoClient liveClient = new EchoClient_HttpClientImpl(httpClient);
      assertThat(liveClient.inspect("aot-client")).isEqualTo("GET:/inspect:aot-client:none");
    }
  }
}
