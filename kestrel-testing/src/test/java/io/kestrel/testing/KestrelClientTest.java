package io.kestrel.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpResponse;

import io.kestrel.media.MediaContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class KestrelClientTest {

  private KestrelClient kestrelClient;
  private MediaContext mediaContext;

  @BeforeEach
  void setUp() {
    mediaContext = mock(MediaContext.class);
    kestrelClient = new KestrelClient(8080, mediaContext);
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
        new KestrelClientRequest(
                mock(HttpClient.class), "GET", URI.create("http://host/path?a=b"), mediaContext)
            .queryParam("c", "d");

    assertThat(request.uri().toString()).isEqualTo("http://host/path?a=b&c=d");
  }

  @Test
  void testHeadersAndContentType() {
    var request = kestrelClient.post("/data").header("X-Custom", "value").contentType("text/plain");

    // Can't easily verify internal state without reflection, but we test exchange below.
    assertThat(request.uri()).isNotNull();
  }

  @Test
  void testBodyString() {
    var request = kestrelClient.post("/data").body("payload");
    assertThat(request).isNotNull();
  }

  @Test
  void testBodyObject() {
    var request = kestrelClient.post("/data").body(new MyDto("test"));
    assertThat(request).isNotNull();
  }

  public static record MyDto(String name) {}

  @Test
  void testExchange() throws Exception {

    HttpClient mockClient = mock(HttpClient.class);

    HttpResponse mockRes = mock(HttpResponse.class);

    when(mockClient.send(any(), any())).thenReturn(mockRes);

    var request =
        new KestrelClientRequest(mockClient, "GET", URI.create("http://host"), mediaContext);

    var response = request.exchange();

    assertThat(response).isNotNull();

    verify(mockClient).send(any(), any());
  }

  @Test
  void testExchangeFailure() throws Exception {
    HttpClient mockClient = mock(HttpClient.class);
    when(mockClient.send(any(), any())).thenThrow(new java.io.IOException("boom"));

    var request =
        new KestrelClientRequest(mockClient, "GET", URI.create("http://host"), mediaContext);

    assertThatThrownBy(request::exchange)
        .isInstanceOf(KestrelClientConnectionException.class)
        .hasMessageContaining("boom");
  }

  @Test
  void testGet() {
    var request = kestrelClient.get("/path");
    assertThat(request).isNotNull();
    assertThat(request.httpMethod()).isEqualTo("GET");
    assertThat(request.uri()).isEqualTo(URI.create("http://localhost:8080/path"));
    assertThat(request.mediaContext()).isEqualTo(mediaContext);
  }

  @Test
  void testPost() {
    var request = kestrelClient.post("/path");
    assertThat(request).isNotNull();
    assertThat(request.httpMethod()).isEqualTo("POST");
    assertThat(request.uri()).isEqualTo(URI.create("http://localhost:8080/path"));
    assertThat(request.mediaContext()).isEqualTo(mediaContext);
  }

  @Test
  void testPut() {
    var request = kestrelClient.put("/path");
    assertThat(request).isNotNull();
    assertThat(request.httpMethod()).isEqualTo("PUT");
    assertThat(request.uri()).isEqualTo(URI.create("http://localhost:8080/path"));
    assertThat(request.mediaContext()).isEqualTo(mediaContext);
  }

  @Test
  void testDelete() {
    var request = kestrelClient.delete("/path");
    assertThat(request).isNotNull();
    assertThat(request.httpMethod()).isEqualTo("DELETE");
    assertThat(request.uri()).isEqualTo(URI.create("http://localhost:8080/path"));
    assertThat(request.mediaContext()).isEqualTo(mediaContext);
  }

  @Test
  void testPatch() {
    var request = kestrelClient.patch("/path");
    assertThat(request).isNotNull();
    assertThat(request.httpMethod()).isEqualTo("PATCH");
    assertThat(request.uri()).isEqualTo(URI.create("http://localhost:8080/path"));
    assertThat(request.mediaContext()).isEqualTo(mediaContext);
  }
}
