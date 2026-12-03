package io.kestrel;

import java.util.List;
import java.util.Objects;

/**
 * Immutable offset/limit page response wrapper.
 *
 * @param items Items in this page.
 * @param total Total number of items across all pages ({@code >= 0}).
 * @param offset Zero-based offset of the first item ({@code >= 0}).
 * @param limit Effective page size ({@code >= 1}).
 * @param hasMore Whether additional items exist beyond this page.
 * @param <T> Item type.
 */
public record Page<T>(List<T> items, long total, int offset, int limit, boolean hasMore) {

  /** Compact constructor defensively copying {@code items} and validating bounds. */
  public Page {
    items = List.copyOf(Objects.requireNonNull(items, "items must not be null"));
    if (total < 0) {
      throw new IllegalArgumentException("total must be >= 0: " + total);
    }
    if (offset < 0) {
      throw new IllegalArgumentException("offset must be >= 0: " + offset);
    }
    if (limit < 1) {
      throw new IllegalArgumentException("limit must be >= 1: " + limit);
    }
  }

  /**
   * Builds a {@link Page} from {@code items}, {@code total}, and {@code request}.
   *
   * @param items Page items.
   * @param total Total item count.
   * @param request Originating {@link PageRequest}.
   * @param <T> Item type.
   * @return Constructed {@link Page}.
   */
  public static <T> Page<T> of(List<T> items, long total, PageRequest request) {
    Objects.requireNonNull(items, "items must not be null");
    Objects.requireNonNull(request, "request must not be null");
    boolean hasMore = (long) request.offset() + items.size() < total;
    return new Page<>(items, total, request.offset(), request.limit(), hasMore);
  }
}
