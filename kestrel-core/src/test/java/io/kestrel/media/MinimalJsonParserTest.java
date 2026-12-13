package io.kestrel.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class MinimalJsonParserTest {

  @Test
  void parsesValidJsonObjectsArraysAndPrimitives() {
    Map<String, Object> parsed =
        MinimalJsonParser.parseObject(
            "{\"str\":\"hi\\n\\t\\u0041\",\"num\":42,\"neg\":-1.5e2,\"bool\":true,\"nil\":null,\"arr\":[1,false,{}]}");
    assertThat(parsed)
        .containsEntry("str", "hi\n\tA")
        .containsEntry("num", 42L)
        .containsEntry("neg", -150.0d)
        .containsEntry("bool", true)
        .containsEntry("nil", null);
    assertThat((List<?>) parsed.get("arr")).hasSize(3);

    Map<String, Object> spaced =
        MinimalJsonParser.parseObject(" { \"k\" : [ 1 , 2 ] , \"u\" : \"\\u0041\" } ");
    assertThat(spaced).containsEntry("k", List.of(1L, 2L)).containsEntry("u", "A");
    assertThat(MinimalJsonParser.parse("{\"a\":".repeat(32) + "1" + "}".repeat(32)))
        .isInstanceOf(Map.class);
    assertThatThrownBy(() -> MinimalJsonParser.parse("{\"a\":".repeat(33) + "1" + "}".repeat(33)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsMalformedInputsAndExcessiveNesting() {
    assertThatThrownBy(() -> MinimalJsonParser.parseObject(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MinimalJsonParser.parseObject("[1,2]"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MinimalJsonParser.parse("{\"a\":1} trailing"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MinimalJsonParser.parse("{\"a\":01}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MinimalJsonParser.parse("{\"a\":\"\u0001\"}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MinimalJsonParser.parse("{\"a\":\"\\x\"}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> MinimalJsonParser.parse("{\"a\":\"\\uZZZZ\"}"))
        .isInstanceOf(IllegalArgumentException.class);

    String deep = "[".repeat(40) + "1" + "]".repeat(40);
    assertThatThrownBy(() -> MinimalJsonParser.parse(deep))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("depth");
  }
}
