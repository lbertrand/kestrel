package io.kestrel.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import io.kestrel.media.MediaContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class KestrelClientResponseTest {

  @Mock private HttpResponse<String> httpResponse;

  @Mock private MediaContext mediaContext;

  private KestrelClientResponse kestrelResponse;

  @BeforeEach
  void setUp() {
    kestrelResponse = new KestrelClientResponse(httpResponse, mediaContext);
  }

  @Test
  void testExpectStatus() {
    when(httpResponse.statusCode()).thenReturn(200);
    kestrelResponse.expectStatus(200);
    verify(httpResponse, times(1)).statusCode();
  }

  @Test
  void testExpectHeader() {
    HttpHeaders headers =
        HttpHeaders.of(Map.of("Content-Type", List.of("application/json")), (n, v) -> true);
    when(httpResponse.headers()).thenReturn(headers);
    kestrelResponse.expectHeader("Content-Type", "application/json");
    verify(httpResponse, times(1)).headers();
  }

  @Test
  void testExpectStatusFailure() {
    when(httpResponse.statusCode()).thenReturn(500);
    org.junit.jupiter.api.Assertions.assertThrows(
        AssertionError.class, () -> kestrelResponse.expectStatus(200));
  }

  @Test
  void testExpectHeaderFailure() {
    HttpHeaders headers = HttpHeaders.of(Map.of(), (n, v) -> true);
    when(httpResponse.headers()).thenReturn(headers);
    org.junit.jupiter.api.Assertions.assertThrows(
        AssertionError.class, () -> kestrelResponse.expectHeader("X-Missing", "value"));
  }

  @Test
  void testExpectBody_string() {
    when(httpResponse.body()).thenReturn("Hello");
    kestrelResponse.expectBody(String.class).isEqualTo("Hello");
    kestrelResponse.expectBody(String.class).contains("ell");
    verify(httpResponse, atLeastOnce()).body();
  }

  @Test
  void testExpectBody_pojo() {
    when(httpResponse.body()).thenReturn("{\"name\":\"test\",\"value\":1}");
    kestrelResponse.expectBody(TestPojo.class).isEqualTo(new TestPojo("test", 1));
    assertThat(kestrelResponse.expectBody(TestPojo.class).get()).isEqualTo(new TestPojo("test", 1));
    verify(httpResponse, atLeastOnce()).body();
  }

  @Test
  void testExpectBody_typeReference() {
    when(httpResponse.body()).thenReturn("[{\"name\":\"test\",\"value\":1}]");
    List<TestPojo> expected = List.of(new TestPojo("test", 1));
    kestrelResponse.expectBody(new TypeReference<List<TestPojo>>() {}).isEqualTo(expected);
  }

  @Test
  void testExpectBodyList() {
    when(httpResponse.body()).thenReturn("[{\"name\":\"test\",\"value\":1}]");
    var listAssertion = kestrelResponse.expectBodyList(new TypeReference<List<TestPojo>>() {});
    listAssertion.hasSize(1);
    listAssertion.containsExactly(new TestPojo("test", 1));
    assertThat(listAssertion.get()).hasSize(1);
    listAssertion.satisfies(l -> assertThat(l).isNotEmpty());
  }

  @Test
  void testExpectBody_pojoSatisfies() {
    when(httpResponse.body()).thenReturn("{\"name\":\"test\",\"value\":1}");

    kestrelResponse
        .expectBody(TestPojo.class)
        .satisfies(
            pojo -> {
              assertThat(pojo.getName()).isEqualTo("test");
              assertThat(pojo.getValue()).isEqualTo(1);
            });
  }

  public static class TestPojo {
    private String name;
    private int value;

    public TestPojo() {}

    public TestPojo(String name, int value) {
      this.name = name;
      this.value = value;
    }

    public String getName() {
      return name;
    }

    public int getValue() {
      return value;
    }

    public void setName(String name) {
      this.name = name;
    }

    public void setValue(int value) {
      this.value = value;
    }

    @Override
    public boolean equals(Object o) {
      if (this == o) {
        return true;
      }
      if (o == null || getClass() != o.getClass()) {
        return false;
      }
      TestPojo testPojo = (TestPojo) o;
      return value == testPojo.value && java.util.Objects.equals(name, testPojo.name);
    }

    @Override
    public int hashCode() {
      return java.util.Objects.hash(name, value);
    }
  }
}
