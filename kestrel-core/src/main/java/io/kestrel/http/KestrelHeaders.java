package io.kestrel.http;

import java.util.List;
import java.util.Optional;

public interface KestrelHeaders {
  Optional<String> first(String name);

  List<String> all(String name);

  boolean contains(String name);

  default Optional<String> contentType() {
    return first("Content-Type");
  }
}
