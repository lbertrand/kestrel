package io.kestrel.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;

import io.kestrel.testing.TestingFakes.FakeHttpClient;
import io.kestrel.testing.TestingFakes.FakeHttpResponse;

import org.junit.jupiter.api.Test;

class KestrelTestingMiscTest {

  @Test
  void testKestrelTestNone() {
    KestrelTest.None none = new KestrelTest.None();
    assertThatThrownBy(none::createApp).isInstanceOf(UnsupportedOperationException.class);
  }

  @Test
  void testKestrelClientException() {
    var fakeRes = new KestrelClientResponse(new FakeHttpResponse<>(500, "err"));
    KestrelClientException ex = new KestrelClientException("msg", fakeRes);
    assertThat(ex.getMessage()).isEqualTo("msg");
    assertThat(ex.getResponse()).isSameAs(fakeRes);
  }

  @Test
  void testBearerTokenRejectsNullOrBlank() {
    var req = new KestrelClientRequest(new FakeHttpClient(), "GET", URI.create("http://localhost"));
    assertThatThrownBy(() -> req.bearerToken(" ")).isInstanceOf(IllegalArgumentException.class);
    assertThat(req.bearerToken("tok-123")).isSameAs(req);
  }
}
