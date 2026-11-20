package io.kestrel.aot.media.json;

import static org.assertj.core.api.Assertions.assertThat;

import io.kestrel.media.json.JsonTypes;

import org.junit.jupiter.api.Test;

class ArrayTypeTest {

  @Test
  void shouldConstructArrayType() {
    assertThat(JsonTypes.arrayOf(String.class)).isNotNull();
  }
}
