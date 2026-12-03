package io.kestrel;

import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Immutable keyset/cursor-based page response wrapper.
 *
 * @param items Items in this page.
 * @param nextCursor Opaque cursor token for fetching the next page, or {@code null} if none.
 * @param hasMore Whether additional items exist after this page.
 * @param <T> Item type.
 */
public record CursorPage<T>(List<T> items, @Nullable String nextCursor, boolean hasMore) {

  /** Compact constructor defensively copying {@code items}. */
  public CursorPage {
    items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
  }

  /**
   * Builds a {@link CursorPage} deriving {@code hasMore} from whether {@code nextCursor} is
   * non-blank.
   *
   * @param items Page items.
   * @param nextCursor Optional cursor token ({@code null} or blank indicates no more pages).
   * @param <T> Item type.
   * @return Constructed {@link CursorPage}.
   */
  public static <T> CursorPage<T> of(List<T> items, @Nullable String nextCursor) {
    String normalized = nextCursor != null && !nextCursor.isBlank() ? nextCursor : null;
    return new CursorPage<>(items, normalized, normalized != null);
  }

  /**
   * Returns an empty {@link CursorPage}.
   *
   * @param <T> Item type.
   * @return Empty {@link CursorPage}.
   */
  public static <T> CursorPage<T> empty() {
    return new CursorPage<>(List.of(), null, false);
  }
}
