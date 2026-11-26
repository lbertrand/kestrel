package io.kestrel.testing;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class KestrelTestingMiscTest {

  @Test
  void testKestrelTestNone() {
    KestrelTest.None none = new KestrelTest.None();
    assertThatThrownBy(none::createApp).isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void testKestrelClientException() {
    var mockRes = org.mockito.Mockito.mock(KestrelClientResponse.class);
    KestrelClientException ex = new KestrelClientException("msg", mockRes);
    org.assertj.core.api.Assertions.assertThat(ex.getMessage()).isEqualTo("msg");
    org.assertj.core.api.Assertions.assertThat(ex.getResponse()).isEqualTo(mockRes);
  }

  @Test
  void testBearerTokenRejectsNullOrBlank() {
    var req =
        new KestrelClientRequest(
            java.net.http.HttpClient.newHttpClient(),
            "GET",
            java.net.URI.create("http://localhost"));
    assertThatThrownBy(() -> req.bearerToken(" ")).isInstanceOf(IllegalArgumentException.class);
    org.assertj.core.api.Assertions.assertThat(req.bearerToken("tok-123")).isSameAs(req);
  }
}
