package io.kestrel.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import io.kestrel.MimeTypes;
import io.kestrel.ProblemDetail;
import io.kestrel.media.MediaReader;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@org.jspecify.annotations.NullUnmarked
class KestrelClientResponseTest {

  private static final MediaReader<TestPojo> POJO_READER =
      in -> {
        String raw = readUtf8(in);
        String name = raw.replace("{\"name\":\"", "").replace("\",\"value\":1}", "");
        return new TestPojo(name, 1);
      };

  private static final MediaReader<List<TestPojo>> POJO_LIST_READER =
      in -> {
        readUtf8(in);
        return List.of(new TestPojo("test", 1));
      };

  @Mock private HttpResponse<String> httpResponse;

  private KestrelClientResponse kestrelResponse;

  @BeforeEach
  void setUp() {
    kestrelResponse = new KestrelClientResponse(httpResponse);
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
    assertThatThrownBy(() -> kestrelResponse.expectStatus(200)).isInstanceOf(AssertionError.class);
  }

  @Test
  void testExpectHeaderFailure() {
    HttpHeaders headers = HttpHeaders.of(Map.of(), (n, v) -> true);
    when(httpResponse.headers()).thenReturn(headers);
    assertThatThrownBy(() -> kestrelResponse.expectHeader("X-Missing", "value"))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void testExpectNoHeader() {
    HttpHeaders empty = HttpHeaders.of(Map.of(), (n, v) -> true);
    when(httpResponse.headers()).thenReturn(empty);
    kestrelResponse.expectNoHeader("Access-Control-Allow-Origin");

    HttpHeaders present =
        HttpHeaders.of(Map.of("Access-Control-Allow-Origin", List.of("*")), (n, v) -> true);
    when(httpResponse.headers()).thenReturn(present);
    assertThatThrownBy(() -> kestrelResponse.expectNoHeader("Access-Control-Allow-Origin"))
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void testExpectProblemDetailAndAssertions() {
    String json =
        "{\"type\":\"https://errors.example.com/nf\",\"title\":\"Not Found\",\"status\":404,"
            + "\"detail\":\"Product 42 missing\",\"instance\":\"/products/42\",\"code\":\"NF42\"}";
    HttpHeaders headers =
        HttpHeaders.of(
            Map.of("Content-Type", List.of(MimeTypes.APPLICATION_PROBLEM_JSON)), (n, v) -> true);
    when(httpResponse.statusCode()).thenReturn(404);
    when(httpResponse.headers()).thenReturn(headers);
    when(httpResponse.body()).thenReturn(json);

    ProblemDetail problem =
        kestrelResponse
            .expectProblemDetail(404)
            .hasStatus(404)
            .hasType("https://errors.example.com/nf")
            .hasTitle("Not Found")
            .hasDetail("Product 42 missing")
            .hasDetailContaining("42")
            .hasInstance("/products/42")
            .hasExtension("code", "NF42")
            .satisfies(p -> assertThat(p.status()).isEqualTo(404))
            .get();
    assertThat(problem.title()).isEqualTo("Not Found");

    when(httpResponse.statusCode()).thenReturn(400);
    assertThatThrownBy(() -> kestrelResponse.expectProblemDetail())
        .isInstanceOf(AssertionError.class);
  }

  @Test
  void testExpectBodyString() {
    when(httpResponse.body()).thenReturn("Hello");
    kestrelResponse.expectBody().isEqualTo("Hello");
    kestrelResponse.expectBody().contains("ell");
    assertThat(kestrelResponse.expectBody().get()).isEqualTo("Hello");
    verify(httpResponse, atLeastOnce()).body();
  }

  @Test
  void testExpectBodyWithMediaReader() {
    when(httpResponse.body()).thenReturn("{\"name\":\"test\",\"value\":1}");
    kestrelResponse.expectBody(POJO_READER).isEqualTo(new TestPojo("test", 1));
    kestrelResponse.expectBody(POJO_READER).contains("name=test");
    assertThat(kestrelResponse.expectBody(POJO_READER).get()).isEqualTo(new TestPojo("test", 1));
    kestrelResponse
        .expectBody(POJO_READER)
        .satisfies(
            pojo -> {
              assertThat(pojo.name()).isEqualTo("test");
              assertThat(pojo.value()).isEqualTo(1);
            });
    verify(httpResponse, atLeastOnce()).body();
  }

  @Test
  void testExpectBodyListWithMediaReader() {
    when(httpResponse.body()).thenReturn("[{\"name\":\"test\",\"value\":1}]");
    var listAssertion = kestrelResponse.expectBodyList(POJO_LIST_READER);
    listAssertion.hasSize(1);
    listAssertion.containsExactly(new TestPojo("test", 1));
    assertThat(listAssertion.get()).hasSize(1);
    listAssertion.satisfies(l -> assertThat(l).isNotEmpty());
  }

  @Test
  void testExpectBodyAndListRejectNullReader() {
    assertThatThrownBy(() -> kestrelResponse.expectBody(null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("reader");
    assertThatThrownBy(() -> kestrelResponse.expectBodyList(null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("reader");
  }

  private static String readUtf8(InputStream in) {
    try {
      return new String(in.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  public record TestPojo(String name, int value) {}
}
