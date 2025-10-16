package io.kestrel.testing;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.function.Consumer;

import io.kestrel.media.MediaContext;

import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbBuilder;

/** Represents the response from a client request. */
public class KestrelClientResponse {

  private final HttpResponse<String> response;
  private final MediaContext mediaContext;

  public KestrelClientResponse(HttpResponse<String> response, MediaContext mediaContext) {
    this.response = response;
    this.mediaContext = mediaContext;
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
   * Returns an assertion object for the response body, deserializing it to the specified type. If
   * the bodyType is String.class, the raw body is returned without JSON deserialization.
   *
   * @param bodyType The type to deserialize the response body into.
   * @param <T> The type of the response body.
   * @return An assertion object for the deserialized response body.
   */
  public <T> BodyAssertion<T> expectBody(Class<T> bodyType) {
    // Robust check for String.class to avoid potential classloader issues
    if (bodyType.equals(String.class)) { // Use .equals() instead of ==
      // If expecting a String, return raw body directly
      return (BodyAssertion<T>) new ObjectBodyAssertion<>(response.body());
    } else {
      // Otherwise, deserialize the body using Jsonb
      Jsonb jsonb = JsonbBuilder.create();
      var deserializedBody = jsonb.fromJson(response.body(), bodyType);
      return new ObjectBodyAssertion<>(deserializedBody);
    }
  }

  /**
   * Returns an assertion object for the response body, deserializing it to the specified type using
   * a {@link TypeReference}.
   *
   * @param typeReference A {@link TypeReference} describing the type to deserialize into.
   * @param <T> The type of the response body.
   * @return An assertion object for the deserialized response body.
   */
  public <T> BodyAssertion<T> expectBody(TypeReference<T> typeReference) {
    Jsonb jsonb = JsonbBuilder.create();
    T deserializedBody = jsonb.fromJson(response.body(), typeReference.getType());
    return new ObjectBodyAssertion<>(deserializedBody);
  }

  /**
   * Deserialize the response body as a String and returns a AssertJ assertion for it.
   *
   * @return A {@link BodyAssertion} for the String body.
   */
  public BodyAssertion<String> expectBody() {
    return new ObjectBodyAssertion<>(response.body());
  }

  /**
   * Returns an assertion object for the response body, deserializing it to a List of the specified
   * element type.
   *
   * @param elementClass The class of the elements in the list.
   * @param <T> The type of elements in the list.
   * @return An assertion object for the deserialized list body.
   */
  public <T> ListBodyAssertion<T> expectBodyList(Class<T> elementClass) {
    Jsonb jsonb = JsonbBuilder.create();
    ParameterizedType listType =
        new ParameterizedType() {
          @Override
          public Type[] getActualTypeArguments() {
            return new Type[] {elementClass};
          }

          @Override
          public Type getRawType() {
            return List.class;
          }

          @Override
          public Type getOwnerType() {
            return null;
          }
        };
    List<T> deserializedList = jsonb.fromJson(response.body(), listType);
    return new ObjectListBodyAssertion<>(deserializedList);
  }

  /**
   * Returns an assertion object for the response body, deserializing it to a List of the specified
   * type using a {@link TypeReference}.
   *
   * @param typeReference A {@link TypeReference} describing the list type (e.g., {@code new
   *     TypeReference<List<Product>>() {}}).
   * @param <T> The type of elements in the list.
   * @return An assertion object for the deserialized list body.
   */
  public <T> ListBodyAssertion<T> expectBodyList(TypeReference<List<T>> typeReference) {
    Jsonb jsonb = JsonbBuilder.create();
    List<T> deserializedList = jsonb.fromJson(response.body(), typeReference.getType());
    return new ObjectListBodyAssertion<>(deserializedList);
  }

  /**
   * An assertion object for a single response body.
   *
   * @param <T> The type of the response body.
   */
  public interface BodyAssertion<T> {
    void isEqualTo(T expectedValue);

    void contains(
        String expectedValue); // Only meaningful for String or objects convertible to string

    T get(); // Added to retrieve the deserialized object for further assertions

    BodyAssertion<T> satisfies(Consumer<T> requirements); // New method for lambda assertions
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
        // If the body is not a string, convert it to a string for comparison.
        // This might not be ideal for all cases, but provides basic functionality.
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
    List<T> get(); // Added to retrieve the deserialized list for further assertions

    @Override
    ListBodyAssertion<T> satisfies(
        Consumer<List<T>> requirements); // New method for lambda assertions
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
    public void containsExactly(T... expectedValues) {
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
