package io.kestrel.media.json;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Type;

import io.kestrel.http.KestrelHeaders;
import io.kestrel.media.MediaSupport;

import jakarta.json.bind.Jsonb;
import jakarta.json.bind.JsonbBuilder;
import jakarta.json.bind.JsonbConfig;
import jakarta.json.bind.config.PropertyVisibilityStrategy;

/**
 * Implementation of JSON support using standard JSON-B (Reflection-based). Configured to support
 * records and public fields out of the box.
 */
public class JsonMediaSupport implements MediaSupport {

  private static final String CONTENT_TYPE_JSON = "application/json";
  private final Jsonb jsonb;

  public JsonMediaSupport() {
    // Configure Jsonb to see all fields (required for records and POJOs without getters)
    JsonbConfig config =
        new JsonbConfig()
            .withPropertyVisibilityStrategy(
                new PropertyVisibilityStrategy() {
                  @Override
                  public boolean isVisible(Field field) {
                    return true;
                  }

                  @Override
                  public boolean isVisible(Method method) {
                    return true;
                  }
                });
    this.jsonb = JsonbBuilder.create(config);
  }

  @Override
  public String name() {
    return "json-reflection";
  }

  @Override
  public <T> T read(InputStream in, Type type, KestrelHeaders headers) {
    return jsonb.fromJson(in, type);
  }

  @Override
  public void write(OutputStream out, Object body, Type type, KestrelHeaders headers) {
    jsonb.toJson(body, type, out);
  }

  @Override
  public boolean supports(KestrelHeaders headers, Type type) {
    // We only handle JSON. We must NOT handle String, byte[] or InputStream
    // as they should be handled by Helidon's default supports.
    if (type == String.class || type == byte[].class || type == InputStream.class) {
      return false;
    }

    if (headers.contentType().isPresent()) {
      return headers.contentType().get().contains(CONTENT_TYPE_JSON);
    }
    if (headers.contains("Accept")) {
      return headers.all("Accept").stream()
          .anyMatch(s -> s.contains(CONTENT_TYPE_JSON) || s.contains("*/*"));
    }
    return false;
  }
}
