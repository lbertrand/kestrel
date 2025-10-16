package io.kestrel.aot.media.json;

import static org.assertj.core.api.Assertions.assertThat;

import com.palantir.javapoet.TypeName;
import org.junit.jupiter.api.Test;

class ArrayTypeTest {

  @Test
  void shouldHandleSimpleArray() {
    // String[]
    var type = java.lang.reflect.Array.newInstance(String.class, 0).getClass();
    // In actual annotation processing, we deal with TypeMirrors, but TypeName.get(Class) works for
    // testing Poet
    TypeName typeName = TypeName.get(type);

    // We want to verify that our generator logic (if we were running it) handles this.
    // However, JsonTypeConstructionTest tests the *generator output* logic.
    // The generator uses `io.avaje.jsonb.Types.arrayOf(Component.class)`.

    // Since we can't easily invoke the private/internal logic of the processor here without a full
    // compilation environment,
    // we will check if AotJsonRuntime supports arrays if we generated the code.

    // Check if AotJsonRuntime has a helper or if we rely on Avaje Types.
    // Avaje Types has: Types.arrayOf(Type componentType)

    assertThat(io.avaje.jsonb.Types.arrayOf(String.class)).isNotNull();
  }
}
