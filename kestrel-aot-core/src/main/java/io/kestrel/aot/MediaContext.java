package io.kestrel.aot;

import java.util.HashMap;
import java.util.Map;

import io.kestrel.aot.api.MediaGenerator;

/** Internal context used during AOT processing to track media types and their generators. */
class MediaContext {
  final Map<String, String> typeToField = new HashMap<>();
  final Map<String, MediaGenerator> typeToGenerator = new HashMap<>();
}
