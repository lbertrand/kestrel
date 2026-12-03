package io.kestrel.http;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.jspecify.annotations.Nullable;

/** Immutable, size-bounded {@code multipart/form-data} submission. */
public final class MultipartForm implements AutoCloseable {

  private final List<MultipartPart> parts;
  private final Map<String, List<MultipartPart>> partsByName;

  MultipartForm(List<MultipartPart> parts) {
    this.parts = List.copyOf(Objects.requireNonNull(parts, "parts must not be null"));
    Map<String, List<MultipartPart>> grouped = new LinkedHashMap<>();
    for (MultipartPart part : this.parts) {
      grouped.computeIfAbsent(part.name(), k -> new ArrayList<>()).add(part);
    }
    Map<String, List<MultipartPart>> immutable = new LinkedHashMap<>(grouped.size());
    grouped.forEach((k, v) -> immutable.put(k, List.copyOf(v)));
    this.partsByName = Collections.unmodifiableMap(immutable);
  }

  /**
   * Parses a {@code multipart/form-data} stream with strict byte and part count bounds.
   *
   * @param contentTypeHeader Request {@code Content-Type} header containing {@code boundary}.
   * @param inputStream Request body stream.
   * @param maxTotalBytes Maximum total request body bytes permitted ({@code >= 1}).
   * @param maxParts Maximum number of parts permitted ({@code >= 1}).
   * @return Parsed {@link MultipartForm}.
   */
  public static MultipartForm parse(
      @Nullable String contentTypeHeader,
      InputStream inputStream,
      long maxTotalBytes,
      int maxParts) {
    return MultipartParser.parse(contentTypeHeader, inputStream, maxTotalBytes, maxParts);
  }

  /** Returns the first {@link MultipartPart} with the given field {@code name}, if present. */
  public Optional<MultipartPart> part(String name) {
    Objects.requireNonNull(name, "name must not be null");
    List<MultipartPart> matching = partsByName.get(name);
    if (matching == null || matching.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(matching.getFirst());
  }

  /** Returns all {@link MultipartPart}s matching the given field {@code name}. */
  public List<MultipartPart> parts(String name) {
    Objects.requireNonNull(name, "name must not be null");
    return partsByName.getOrDefault(name, List.of());
  }

  /** Returns all parsed {@link MultipartPart}s in wire order. */
  public List<MultipartPart> parts() {
    return parts;
  }

  /** Returns the UTF-8 string value of the first part matching {@code name}, if present. */
  public Optional<String> field(String name) {
    return part(name).map(MultipartPart::asString);
  }

  @Override
  public void close() {
    // In-memory bounded form requires no external cleanup
  }
}
