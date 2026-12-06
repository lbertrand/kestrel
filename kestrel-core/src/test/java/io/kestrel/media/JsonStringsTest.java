package io.kestrel.media;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class JsonStringsTest {

  @Test
  void quotesSpecialAndControlCharacters() {
    assertThat(JsonStrings.quote("plain")).isEqualTo("\"plain\"");
    assertThat(JsonStrings.quote("a\"b\\c\b\f\n\r\t\u0001"))
        .isEqualTo("\"a\\\"b\\\\c\\b\\f\\n\\r\\t\\u0001\"");
  }
}
