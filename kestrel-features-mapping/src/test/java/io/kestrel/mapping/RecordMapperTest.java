package io.kestrel.mapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;

class RecordMapperTest {

  record Source(long id, String name) {}

  record Target(long id, String label) {}

  @Test
  void mapsListsSetsOptionalsComposesAndIdentity() {
    RecordMapper<Source, Target> mapper =
        s -> new Target(s.id(), s.name().toUpperCase(Locale.ROOT));

    assertThat(mapper.map(new Source(1L, "abc"))).isEqualTo(new Target(1L, "ABC"));

    assertThat(mapper.mapList(null)).isEmpty();
    assertThat(mapper.mapList(List.of())).isEmpty();
    List<Target> mappedList = mapper.mapList(List.of(new Source(1L, "a"), new Source(2L, "b")));
    assertThat(mappedList).containsExactly(new Target(1L, "A"), new Target(2L, "B"));
    assertThatThrownBy(() -> mappedList.add(new Target(3L, "C")))
        .isInstanceOf(UnsupportedOperationException.class);

    assertThat(mapper.mapSet(null)).isEmpty();
    assertThat(mapper.mapSet(Set.of())).isEmpty();
    Set<Source> orderedSources = new LinkedHashSet<>();
    orderedSources.add(new Source(1L, "first"));
    orderedSources.add(new Source(2L, "second"));
    Set<Target> mappedSet = mapper.mapSet(orderedSources);
    assertThat(mappedSet).containsExactly(new Target(1L, "FIRST"), new Target(2L, "SECOND"));
    assertThatThrownBy(() -> mappedSet.add(new Target(3L, "THIRD")))
        .isInstanceOf(UnsupportedOperationException.class);

    assertThat(mapper.mapOptional(Optional.empty())).isEmpty();
    assertThat(mapper.mapOptional(Optional.of(new Source(7L, "hi"))))
        .contains(new Target(7L, "HI"));
    assertThatThrownBy(() -> invokeMapOptionalNull(mapper))
        .isInstanceOf(NullPointerException.class);

    RecordMapper<Source, String> chained = mapper.andThen(Target::label);
    assertThat(chained.map(new Source(9L, "hello"))).isEqualTo("HELLO");

    RecordMapper<Source, Source> idMapper = RecordMapper.identity();
    Source src = new Source(5L, "same");
    assertThat(idMapper.map(src)).isSameAs(src);
  }

  @SuppressWarnings("NullOptional")
  @org.jspecify.annotations.NullUnmarked
  private static Optional<Target> invokeMapOptionalNull(RecordMapper<Source, Target> mapper) {
    return mapper.mapOptional(null);
  }
}
