package io.kestrel;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Composite {@link ExceptionMapper} evaluating custom mappers first and typed {@link
 * ExceptionHandler} entries in descending inheritance-depth order (most specific subtype first).
 */
public final class CompositeExceptionMapper implements ExceptionMapper {

  private final List<ExceptionMapper> customMappers;
  private final List<TypedEntry<?>> typedEntries;

  /**
   * Creates a composite exception mapper from custom mappers and typed exception handlers.
   *
   * @param customMappers Custom exception mappers evaluated in registration order.
   * @param typedHandlers Typed exception handlers sorted by exception inheritance depth.
   */
  public CompositeExceptionMapper(
      List<ExceptionMapper> customMappers,
      Map<Class<? extends Throwable>, ExceptionHandler<? extends Throwable>> typedHandlers) {
    this.customMappers = List.copyOf(customMappers);
    var entries = new ArrayList<TypedEntry<?>>(typedHandlers.size());
    for (var entry : typedHandlers.entrySet()) {
      entries.add(toTypedEntry(entry.getKey(), entry.getValue()));
    }
    entries.sort(Comparator.<TypedEntry<?>>comparingInt(TypedEntry::depth).reversed());
    this.typedEntries = List.copyOf(entries);
  }

  @Override
  public boolean handle(Throwable throwable, KestrelRequest request, KestrelResponse response) {
    if (throwable == null) {
      return false;
    }
    for (ExceptionMapper mapper : customMappers) {
      if (mapper.handle(throwable, request, response)) {
        return true;
      }
    }
    for (TypedEntry<?> entry : typedEntries) {
      if (entry.tryHandle(throwable, request, response)) {
        return true;
      }
    }
    return false;
  }

  @SuppressWarnings("unchecked")
  private static <E extends Throwable> TypedEntry<E> toTypedEntry(
      Class<? extends Throwable> type, ExceptionHandler<? extends Throwable> handler) {
    return new TypedEntry<>((Class<E>) type, (ExceptionHandler<E>) handler, hierarchyDepth(type));
  }

  private static int hierarchyDepth(Class<?> type) {
    int depth = 0;
    Class<?> current = type;
    while (current != null && current != Object.class) {
      depth++;
      current = current.getSuperclass();
    }
    return depth;
  }

  private record TypedEntry<E extends Throwable>(
      Class<E> type, ExceptionHandler<E> handler, int depth) {
    boolean tryHandle(Throwable throwable, KestrelRequest request, KestrelResponse response) {
      if (type.isInstance(throwable)) {
        handler.handle(type.cast(throwable), request, response);
        return true;
      }
      return false;
    }
  }
}
