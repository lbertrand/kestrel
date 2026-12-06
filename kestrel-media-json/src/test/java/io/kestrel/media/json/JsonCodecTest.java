package io.kestrel.media.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.kestrel.MimeTypes;
import io.kestrel.exception.MediaMappingException;

import io.avaje.jsonb.Json;
import org.jspecify.annotations.NullUnmarked;
import org.junit.jupiter.api.Test;

public class JsonCodecTest {

  @Json
  public record Person(String name, int age) {}

  @Json
  public record Box<T>(T value) {}

  @Test
  void shouldExposeApplicationJsonContentType() {
    JsonCodec<Person> codec = JsonCodec.of(Person.class);
    assertThat(codec.contentType()).isEqualTo(MimeTypes.APPLICATION_JSON);
    assertThat(JsonCodec.of(Person.class)).isSameAs(codec);
  }

  @Test
  void shouldRoundTripRecordWithClassAndTypeFactories() {
    var person = new Person("Kestrel", 25);
    JsonCodec<Person> classCodec = JsonCodec.of(Person.class);
    JsonCodec<Person> typeCodec = JsonCodec.of((Type) Person.class);

    var out = new ByteArrayOutputStream();
    classCodec.write(person, out);
    String json = out.toString(StandardCharsets.UTF_8);

    assertThat(json).contains("\"name\":\"Kestrel\"").contains("\"age\":25");

    Person decoded =
        typeCodec.read(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)));
    assertThat(decoded).isEqualTo(person);
  }

  @Test
  void shouldRoundTripCollectionsAndNestedMaps() {
    JsonCodec<List<Person>> listCodec = JsonCodec.listOf(Person.class);
    var people = List.of(new Person("Ada", 36), new Person("Grace", 85));

    var listOut = new ByteArrayOutputStream();
    listCodec.write(people, listOut);
    assertThat(listCodec.read(bytes(listOut))).containsExactlyElementsOf(people);

    JsonCodec<List<List<String>>> nestedListCodec =
        JsonCodec.listOf(JsonTypes.listOf(String.class));
    var nested = List.of(List.of("a", "b"), List.of("c"));
    var nestedOut = new ByteArrayOutputStream();
    nestedListCodec.write(nested, nestedOut);
    assertThat(nestedListCodec.read(bytes(nestedOut))).isEqualTo(nested);

    JsonCodec<Set<String>> setCodec = JsonCodec.setOf(String.class);
    var tagsOut = new ByteArrayOutputStream();
    setCodec.write(Set.of("aot", "loom"), tagsOut);
    assertThat(setCodec.read(bytes(tagsOut))).containsExactlyInAnyOrder("aot", "loom");

    JsonCodec<Set<List<String>>> nestedSetCodec = JsonCodec.setOf(JsonTypes.listOf(String.class));
    var nestedSet = Set.of(List.of("x"));
    var nestedSetOut = new ByteArrayOutputStream();
    nestedSetCodec.write(nestedSet, nestedSetOut);
    assertThat(nestedSetCodec.read(bytes(nestedSetOut))).isEqualTo(nestedSet);

    JsonCodec<Map<String, Person>> mapCodec = JsonCodec.mapOf(Person.class);
    var map = Map.of("lead", new Person("Ada", 36));
    var mapOut = new ByteArrayOutputStream();
    mapCodec.write(map, mapOut);
    assertThat(mapCodec.read(bytes(mapOut))).isEqualTo(map);

    JsonCodec<Map<String, List<Person>>> nestedMapCodec =
        JsonCodec.mapOf(JsonTypes.listOf(Person.class));
    var catalog = Map.of("team", people);
    var catalogOut = new ByteArrayOutputStream();
    nestedMapCodec.write(catalog, catalogOut);
    assertThat(nestedMapCodec.read(bytes(catalogOut))).isEqualTo(catalog);
  }

  @Test
  void shouldRoundTripArrayAndCustomParameterizedType() {
    JsonCodec<Person[]> arrayCodec = JsonCodec.of(JsonTypes.arrayOf(Person.class));
    Person[] array = new Person[] {new Person("Alice", 30), new Person("Bob", 40)};

    var arrayOut = new ByteArrayOutputStream();
    arrayCodec.write(array, arrayOut);
    assertThat(arrayCodec.read(bytes(arrayOut))).containsExactly(array);

    JsonCodec<Box<Person>> boxCodec =
        JsonCodec.of(JsonTypes.parameterized(Box.class, Person.class));
    var box = new Box<>(new Person("Duke", 30));

    var boxOut = new ByteArrayOutputStream();
    boxCodec.write(box, boxOut);
    assertThat(boxCodec.read(bytes(boxOut))).isEqualTo(box);
  }

  @Test
  @NullUnmarked
  void shouldHandleNullValues() {
    JsonCodec<Person> codec = JsonCodec.of(Person.class);

    var out = new ByteArrayOutputStream();
    codec.write(null, out);
    assertThat(out.toString(StandardCharsets.UTF_8)).isIn("", "null");

    Person decoded = codec.read(new ByteArrayInputStream("null".getBytes(StandardCharsets.UTF_8)));
    assertThat(decoded).isNull();
  }

  @Test
  @NullUnmarked
  void shouldRejectNullArguments() {
    JsonCodec<Person> codec = JsonCodec.of(Person.class);

    assertThatThrownBy(() -> JsonCodec.of((Class<Person>) null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> JsonCodec.of((Type) null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> codec.read(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> codec.write(new Person("A", 1), null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> JsonTypes.listOf(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> JsonTypes.setOf(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> JsonTypes.mapOf(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> JsonTypes.arrayOf(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> JsonTypes.parameterized(null, String.class))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> JsonTypes.parameterized(Box.class, (Type[]) null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void shouldWrapWriteFailureInMediaMappingException() {
    JsonCodec<Person> codec = JsonCodec.of(Person.class);
    OutputStream failingOut = new FailingOutputStream();

    assertThatThrownBy(() -> codec.write(new Person("Fail", 1), failingOut))
        .isInstanceOf(MediaMappingException.class)
        .hasMessageContaining("Failed to serialize JSON");
  }

  private static ByteArrayInputStream bytes(ByteArrayOutputStream out) {
    return new ByteArrayInputStream(out.toByteArray());
  }

  private static final class FailingOutputStream extends OutputStream {

    @Override
    public void write(int b) throws IOException {
      throw new IOException("stream failure");
    }
  }
}
