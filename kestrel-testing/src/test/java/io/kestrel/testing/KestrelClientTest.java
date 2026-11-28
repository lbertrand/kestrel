package io.kestrel.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;

import io.kestrel.media.MediaWriter;
import io.kestrel.testing.TestingFakes.FakeHttpClient;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class KestrelClientTest {

  private KestrelClient kestrelClient;

  @BeforeEach
  void setUp() {
    kestrelClient = new KestrelClient(8080);
  }

  @Test
  void testQueryParams() {
    var request =
        kestrelClient
            .get("/search")
            .queryParam("q", "kestrel")
            .queryParam("tags", "java")
            .queryParam("tags", "web");

    assertThat(request.uri().toString())
        .isEqualTo("http://localhost:8080/search?q=kestrel&tags=java&tags=web");
  }

  @Test
  void testQueryParamsWithExistingQuery() {
    var request =
        new KestrelClientRequest(new FakeHttpClient(), "GET", URI.create("http://host/path?a=b"))
            .queryParam("c", "d");

    assertThat(request.uri().toString()).isEqualTo("http://host/path?a=b&c=d");
  }

  @Test
  void testHeadersAndContentType() {
    var request = kestrelClient.post("/data").header("X-Custom", "value").contentType("text/plain");

    assertThat(request.uri()).isNotNull();
  }

  @Test
  void testBodyString() {
    var request = kestrelClient.post("/data").body("payload");
    assertThat(request).isNotNull();
  }

  @Test
  void testOptionsRequest() {
    var request = kestrelClient.options("/cors");
    assertThat(request.httpMethod()).isEqualTo("OPTIONS");
    assertThat(request.uri().toString()).isEqualTo("http://localhost:8080/cors");
  }

  @Test
  void testBodyWithMediaWriterSetsContentTypeWhenNonBlank() {
    FakeHttpClient fakeClient = new FakeHttpClient();

    var request =
        new KestrelClientRequest(fakeClient, "POST", URI.create("http://host/data"))
            .body(new MyDto("test"), new MyDtoWriter("application/json"));

    request.exchange();

    assertThat(fakeClient.sentRequests()).hasSize(1);
    assertThat(fakeClient.sentRequests().getFirst().headers().firstValue("Content-Type"))
        .hasValue("application/json");
  }

  @Test
  void testBodyWithMediaWriterSkipsBlankOrNullContentType() {
    FakeHttpClient fakeClient = new FakeHttpClient();

    new KestrelClientRequest(fakeClient, "POST", URI.create("http://host/null"))
        .body(new MyDto("a"), new MyDtoWriter(null))
        .exchange();

    new KestrelClientRequest(fakeClient, "POST", URI.create("http://host/blank"))
        .body(new MyDto("b"), new MyDtoWriter("  "))
        .exchange();

    assertThat(fakeClient.sentRequests()).hasSize(2);
    for (var sent : fakeClient.sentRequests()) {
      assertThat(sent.headers().firstValue("Content-Type")).isEmpty();
    }
  }

  @Test
  void testBodyWithNullMediaWriterThrows() {
    assertThatThrownBy(() -> kestrelClient.post("/data").body(new MyDto("x"), null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("writer");
  }

  @Test
  void testExchange() {
    FakeHttpClient fakeClient = new FakeHttpClient();

    var request = new KestrelClientRequest(fakeClient, "GET", URI.create("http://host"));
    var response = request.exchange();

    assertThat(response).isNotNull();
    assertThat(fakeClient.sentRequests()).hasSize(1);
  }

  @Test
  void testExchangeFailure() {
    FakeHttpClient fakeClient = new FakeHttpClient().failing(new IOException("boom"));

    var request = new KestrelClientRequest(fakeClient, "GET", URI.create("http://host"));

    assertThatThrownBy(request::exchange)
        .isInstanceOf(KestrelClientConnectionException.class)
        .hasMessageContaining("boom");
  }

  @Test
  void testHttpMethodFactories() {
    assertThat(kestrelClient.get("/path").httpMethod()).isEqualTo("GET");
    assertThat(kestrelClient.post("/path").httpMethod()).isEqualTo("POST");
    assertThat(kestrelClient.put("/path").httpMethod()).isEqualTo("PUT");
    assertThat(kestrelClient.delete("/path").httpMethod()).isEqualTo("DELETE");
    assertThat(kestrelClient.patch("/path").httpMethod()).isEqualTo("PATCH");
    assertThat(kestrelClient.get("/path").uri())
        .isEqualTo(URI.create("http://localhost:8080/path"));
  }

  public record MyDto(String name) {}

  private record MyDtoWriter(String contentType) implements MediaWriter<MyDto> {

    @Override
    public void write(MyDto value, OutputStream out) {
      try {
        out.write(("{\"name\":\"" + value.name() + "\"}").getBytes(StandardCharsets.UTF_8));
      } catch (IOException e) {
        throw new IllegalStateException(e);
      }
    }
  }
}
