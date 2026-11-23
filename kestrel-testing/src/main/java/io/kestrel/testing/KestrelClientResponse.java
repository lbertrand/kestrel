package io.kestrel.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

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

    public ObjectBodyAssertion(T body) {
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

    void containsExactly(T... expectedValues);

    @Override
    List<T> get();

    @Override
    ListBodyAssertion<T> satisfies(Consumer<List<T>> requirements);
  }

  private static class ObjectListBodyAssertion<T> extends ObjectBodyAssertion<List<T>>
      implements ListBodyAssertion<T> {

    private final List<T> bodyList;

    public ObjectListBodyAssertion(List<T> bodyList) {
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
