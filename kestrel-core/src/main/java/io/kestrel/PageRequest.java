package io.kestrel;

import java.util.Objects;

/**
 * Immutable, DoS-clamped offset/limit pagination request.
 *
 * @param offset Non-negative zero-based item offset ({@code >= 0}).
 * @param limit Effective page size clamped to {@code [1, maxLimit]}.
 * @param maxLimit Maximum allowed page size ({@code >= 1}).
 */
public record PageRequest(int offset, int limit, int maxLimit) {

  /** Compact constructor validating bounds and clamping {@code limit} to {@code maxLimit}. */
  public PageRequest {
    if (maxLimit < 1) {
      throw new IllegalArgumentException("maxLimit must be >= 1: " + maxLimit);
    }
    if (offset < 0) {
      throw new IllegalArgumentException("offset must be >= 0: " + offset);
    }
    if (limit < 1) {
      throw new IllegalArgumentException("limit must be >= 1: " + limit);
    }
    limit = Math.min(limit, maxLimit);
  }

  /**
   * Creates a {@link PageRequest} with {@code maxLimit == limit}.
   *
   * @param offset Non-negative offset.
   * @param limit Positive limit.
   * @return A new {@link PageRequest}.
   */
  public static PageRequest of(int offset, int limit) {
    return new PageRequest(offset, limit, limit);
  }

  /**
   * Creates a {@link PageRequest} clamping {@code limit} to {@code maxLimit}.
   *
   * @param offset Non-negative offset.
   * @param limit Requested positive limit.
   * @param maxLimit Maximum permitted limit.
   * @return A new {@link PageRequest}.
   */
  public static PageRequest of(int offset, int limit, int maxLimit) {
    return new PageRequest(offset, limit, maxLimit);
  }

  /**
   * Extracts {@code offset} and {@code limit} query parameters from {@code req}, applying {@code
   * defaultLimit} when {@code limit} is absent and clamping to {@code maxLimit}.
   *
   * @param req Incoming request.
   * @param defaultLimit Default limit when {@code limit} query parameter is omitted.
   * @param maxLimit Maximum allowed limit.
   * @return Clamped {@link PageRequest}.
   */
  public static PageRequest fromQuery(KestrelRequest req, int defaultLimit, int maxLimit) {
    Objects.requireNonNull(req, "req must not be null");
    if (defaultLimit < 1) {
      throw new IllegalArgumentException("defaultLimit must be >= 1: " + defaultLimit);
    }
    if (maxLimit < 1) {
      throw new IllegalArgumentException("maxLimit must be >= 1: " + maxLimit);
    }
    int offset = parseIntParam(req, "offset", 0);
    int limit = parseIntParam(req, "limit", defaultLimit);
    return new PageRequest(offset, limit, maxLimit);
  }

  private static int parseIntParam(KestrelRequest req, String name, int defaultValue) {
    var rawOpt = req.queryParam(name);
    if (rawOpt.isEmpty() || rawOpt.get().isBlank()) {
      return defaultValue;
    }
    String raw = rawOpt.get().trim();
    try {
      return Integer.parseInt(raw);
    } catch (NumberFormatException e) {
      throw new IllegalArgumentException("Invalid integer query parameter '" + name + "': " + raw);
    }
  }
}
