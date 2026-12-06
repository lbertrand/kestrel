package io.kestrel.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

class JwtJsonParserTest {

  @Test
  void parsesNestedObjectsArraysPrimitivesAndEscapes() {
    String json =
        """
        {
          "sub": "user-1",
          "exp": 1700000000,
          "ratio": 1.5e2,
          "active": true,
          "deleted": false,
          "note": null,
          "escaped": "line\\n\\t\\"quote\\"\\\\\\/\\b\\f\\r\\u0041",
          "roles": ["ADMIN", "USER"],
          "emptyArr": [],
          "emptyObj": {}
        }
        """;

    var obj = JwtJsonParser.parseObject(json);
    assertThat(obj.get("sub")).isEqualTo("user-1");
    assertThat(obj.get("exp")).isEqualTo(1700000000L);
    assertThat(obj.get("ratio")).isEqualTo(150.0d);
    assertThat(obj.get("active")).isEqualTo(true);
    assertThat(obj.get("deleted")).isEqualTo(false);
    assertThat(obj.get("note")).isNull();
    assertThat(obj.get("escaped")).isEqualTo("line\n\t\"quote\"\\/\b\f\rA");
    assertThat(obj.get("roles")).isEqualTo(List.of("ADMIN", "USER"));
    assertThat(JwtJsonParser.parse("[1, true]")).isEqualTo(List.of(1L, true));
  }

  @Test
  void rejectsMalformedJsonInputs() {
    assertThatThrownBy(() -> JwtJsonParser.parseObject(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parseObject("[]"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("{ \"a\": 1 } trailing"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("{\"a\": \"unterminated"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("{\"a\": \"\\q\"}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("{\"a\": \"\\u12\"}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("{\"a\": tru}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("{\"a\": nul}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("{\"a\": @}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("{")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("{\"a\" 1}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("{\"a\":1 2}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("[1 2]"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("\"\\"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("falx"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> JwtJsonParser.parse("{\"a\":"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
