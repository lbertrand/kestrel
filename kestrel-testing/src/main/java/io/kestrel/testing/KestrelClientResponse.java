package io.kestrel.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import io.kestrel.MimeTypes;
import io.kestrel.ProblemDetail;
import io.kestrel.http.HttpHeaderNames;
import io.kestrel.media.MediaReader;

/** Represents the response from a client request. */
public class KestrelClientResponse {

  private final HttpResponse<String> response;

  public KestrelClientResponse(HttpResponse<String> response) {
    this.response = response;
  }

  /**
   * Asserts that the response status code is the expected value.
   *
   * @param expectedStatus The expected status code.
   * @return This response instance for chaining.
   */
  public KestrelClientResponse expectStatus(int expectedStatus) {
    assertThat(response.statusCode()).isEqualTo(expectedStatus);
    return this;
  }

  /**
   * Returns the first value of the named response header, if present.
   *
   * @param name The header name.
   * @return Optional header value.
   */
  public java.util.Optional<String> header(String name) {
    return response.headers().firstValue(name);
  }

  /**
   * Asserts that the response has a header with the expected name and value.
   *
   * @param name The name of the header.
   * @param value The expected value of the header.
   * @return This response instance for chaining.
   */
  public KestrelClientResponse expectHeader(String name, String value) {
    assertThat(response.headers().firstValue(name)).hasValue(value);
    return this;
  }

  /**
   * Asserts that the response does not contain a header with the given name.
   *
   * @param name The name of the header expected to be absent.
   * @return This response instance for chaining.
   */
  public KestrelClientResponse expectNoHeader(String name) {
    assertThat(response.headers().firstValue(name)).isEmpty();
    return this;
  }

  /**
   * Returns an assertion object for the raw response body as a String.
   *
   * @return A {@link BodyAssertion} for the String body.
   */
  public BodyAssertion<String> expectBody() {
    return new ObjectBodyAssertion<>(response.body());
  }

  /**
   * Deserializes the response body using an explicit zero-reflection {@link MediaReader} and
   * returns an assertion object for it.
   *
   * @param reader The reader used to deserialize the response body.
   * @param <T> The target type.
   * @return An assertion object for the deserialized response body.
   */
  public <T> BodyAssertion<T> expectBody(MediaReader<T> reader) {
    Objects.requireNonNull(reader, "reader must not be null");
    T deserializedBody =
        reader.read(new ByteArrayInputStream(response.body().getBytes(StandardCharsets.UTF_8)));
    return new ObjectBodyAssertion<>(deserializedBody);
  }

  /**
   * Deserializes the response body using an explicit zero-reflection {@link MediaReader} and
   * returns a list assertion object for it.
   *
   * @param reader The reader used to deserialize the list response body.
   * @param <T> The type of elements in the list.
   * @return An assertion object for the deserialized list body.
   */
  public <T> ListBodyAssertion<T> expectBodyList(MediaReader<List<T>> reader) {
    Objects.requireNonNull(reader, "reader must not be null");
    List<T> deserializedList =
        reader.read(new ByteArrayInputStream(response.body().getBytes(StandardCharsets.UTF_8)));
    return new ObjectListBodyAssertion<>(deserializedList);
  }

  /**
   * Asserts that the response has {@code Content-Type: application/problem+json}, deserializes the
   * RFC 9457 {@link ProblemDetail} payload, verifies its {@code status} matches the HTTP status
   * code, and returns a fluent {@link ProblemDetailAssertion}.
   *
   * @return An assertion object for the deserialized {@link ProblemDetail}.
   */
  public ProblemDetailAssertion expectProblemDetail() {
    expectHeader(HttpHeaderNames.CONTENT_TYPE, MimeTypes.APPLICATION_PROBLEM_JSON);
    ProblemDetail problem =
        ProblemDetail.codec()
            .read(new ByteArrayInputStream(response.body().getBytes(StandardCharsets.UTF_8)));
    assertThat(problem.status()).isEqualTo(response.statusCode());
    return new ProblemDetailAssertion(problem);
  }

  /**
   * Asserts that the response has the expected HTTP status code and {@code Content-Type:
   * application/problem+json}, deserializes the RFC 9457 {@link ProblemDetail} payload, and returns
   * a fluent {@link ProblemDetailAssertion}.
   *
   * @param expectedStatus The expected HTTP status code.
   * @return An assertion object for the deserialized {@link ProblemDetail}.
   */
  public ProblemDetailAssertion expectProblemDetail(int expectedStatus) {
    expectStatus(expectedStatus);
    return expectProblemDetail();
  }

  /** Fluent assertion helper for RFC 9457 {@link ProblemDetail} responses. */
  public static final class ProblemDetailAssertion {

    private final ProblemDetail problem;

    private ProblemDetailAssertion(ProblemDetail problem) {
      this.problem = problem;
    }

    /** Asserts that {@link ProblemDetail#status()} equals {@code expected}. */
    public ProblemDetailAssertion hasStatus(int expected) {
      assertThat(problem.status()).isEqualTo(expected);
      return this;
    }

    /** Asserts that {@link ProblemDetail#type()} equals {@code expected}. */
    public ProblemDetailAssertion hasType(String expected) {
      assertThat(problem.type()).isEqualTo(expected);
      return this;
    }

    /** Asserts that {@link ProblemDetail#title()} equals {@code expected}. */
    public ProblemDetailAssertion hasTitle(String expected) {
      assertThat(problem.title()).isEqualTo(expected);
      return this;
    }

    /** Asserts that {@link ProblemDetail#detail()} equals {@code expected}. */
    public ProblemDetailAssertion hasDetail(String expected) {
      assertThat(problem.detail()).isEqualTo(expected);
      return this;
    }

    /** Asserts that {@link ProblemDetail#detail()} contains {@code substring}. */
    public ProblemDetailAssertion hasDetailContaining(String substring) {
      assertThat(problem.detail()).contains(substring);
      return this;
    }

    /** Asserts that {@link ProblemDetail#instance()} equals {@code expected}. */
    public ProblemDetailAssertion hasInstance(String expected) {
      assertThat(problem.instance()).isEqualTo(expected);
      return this;
    }

    /** Asserts that {@link ProblemDetail#extensions()} contains {@code key -> expected}. */
    public ProblemDetailAssertion hasExtension(String key, Object expected) {
      assertThat(problem.extensions()).containsEntry(key, expected);
      return this;
    }

    /** Runs custom assertions against the deserialized {@link ProblemDetail}. */
    public ProblemDetailAssertion satisfies(Consumer<ProblemDetail> requirements) {
      requirements.accept(problem);
      return this;
    }

    /** Returns the deserialized {@link ProblemDetail}. */
    public ProblemDetail get() {
      return problem;
    }
  }

  /**
   * An assertion object for a single response body.
   *
   * @param <T> The type of the response body.
   */
  public interface BodyAssertion<T> {
    void isEqualTo(T expectedValue);

    void contains(String expectedValue);

    T get();

    BodyAssertion<T> satisfies(Consumer<T> requirements);
  }

  private static class ObjectBodyAssertion<T> implements BodyAssertion<T> {

    private final T body;

    ObjectBodyAssertion(T body) {
      this.body = body;
    }

    @Override
    public void isEqualTo(T expectedValue) {
      assertThat(body).isEqualTo(expectedValue);
    }

    @Override
    public void contains(String expectedValue) {
      if (body instanceof String s) {
        assertThat(s).contains(expectedValue);
      } else {
        assertThat(body.toString()).contains(expectedValue);
      }
    }

    @Override
    public T get() {
      return body;
    }

    @Override
    public BodyAssertion<T> satisfies(Consumer<T> requirements) {
      requirements.accept(body);
      return this;
    }
  }

  /**
   * An assertion object for a list response body.
   *
   * @param <T> The type of elements in the list.
   */
  public interface ListBodyAssertion<T> extends BodyAssertion<List<T>> {
    void hasSize(int size);

    @SuppressWarnings("unchecked")
    void containsExactly(T... expectedValues);

    @Override
    List<T> get();

    @Override
    ListBodyAssertion<T> satisfies(Consumer<List<T>> requirements);
  }

  private static class ObjectListBodyAssertion<T> extends ObjectBodyAssertion<List<T>>
      implements ListBodyAssertion<T> {

    private final List<T> bodyList;

    ObjectListBodyAssertion(List<T> bodyList) {
      super(bodyList);
      this.bodyList = bodyList;
    }

    @Override
    public void hasSize(int size) {
      assertThat(bodyList).hasSize(size);
    }

    @Override
    @SafeVarargs
    public final void containsExactly(T... expectedValues) {
      assertThat(bodyList).containsExactly(expectedValues);
    }

    @Override
    public List<T> get() {
      return bodyList;
    }

    @Override
    public ListBodyAssertion<T> satisfies(Consumer<List<T>> requirements) {
      requirements.accept(bodyList);
      return this;
    }
  }
}
