package io.kestrel.mapping;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * Zero-reflection functional mapper converting a source record or value of type {@code S} into a
 * target record or value of type {@code T}.
 *
 * @param <S> Source type.
 * @param <T> Target type.
 */
@FunctionalInterface
public interface RecordMapper<S, T> {

  /** Maps a single source value to its target representation. */
  T map(S source);

  /**
   * Maps all elements of {@code sources} into an unmodifiable {@link List}, returning an empty list
   * when {@code sources} is {@code null} or empty.
   */
  default List<T> mapList(@Nullable List<S> sources) {
    if (sources == null || sources.isEmpty()) {
      return List.of();
    }
    List<T> result = new ArrayList<>(sources.size());
    for (S source : sources) {
      result.add(map(source));
    }
    return Collections.unmodifiableList(result);
  }

  /**
   * Maps all elements of {@code sources} into an unmodifiable insertion-ordered {@link Set},
   * returning an empty set when {@code sources} is {@code null} or empty.
   */
  default Set<T> mapSet(@Nullable Set<S> sources) {
    if (sources == null || sources.isEmpty()) {
      return Set.of();
    }
    Set<T> result = LinkedHashSet.newLinkedHashSet(sources.size());
    for (S source : sources) {
      result.add(map(source));
    }
    return Collections.unmodifiableSet(result);
  }

  /**
   * Maps an {@link Optional} source value, returning {@link Optional#empty()} when {@code source}
   * is empty.
   */
  default Optional<T> mapOptional(Optional<S> source) {
    Objects.requireNonNull(source, "source must not be null");
    if (source.isEmpty()) {
      return Optional.empty();
    }
    return Optional.ofNullable(map(source.get()));
  }

  /** Composes this mapper with {@code after}, applying this mapper first and then {@code after}. */
  default <R> RecordMapper<S, R> andThen(RecordMapper<? super T, ? extends R> after) {
    Objects.requireNonNull(after, "after must not be null");
    return source -> after.map(map(source));
  }

  /** Returns a mapper that always returns its input argument unchanged. */
  static <T> RecordMapper<T, T> identity() {
    return source -> source;
  }
}
