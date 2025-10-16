package io.kestrel.aot.media.json;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;

import io.kestrel.http.KestrelHeaders;
import io.kestrel.media.MediaSupport;

import io.avaje.jsonb.Jsonb;

/** Implementation of JSON support using AOT generation (Avaje). */
public class AotJsonMediaSupport implements MediaSupport {

  private static final String CONTENT_TYPE_JSON = "application/json";
  private final Jsonb jsonb;

  public AotJsonMediaSupport() {
    this.jsonb = Jsonb.builder().build();
  }

  @Override
  public String name() {
    return "json-aot";
  }

  @Override
  @SuppressWarnings("unchecked")
  public <T> T read(InputStream in, Type type, KestrelHeaders headers) {
    return (T) jsonb.type(type).fromJson(in);
  }

  @Override
  public void write(OutputStream out, Object body, Type type, KestrelHeaders headers) {
    jsonb.type(type).toJson(body, out);
  }

  @Override
  public boolean supports(KestrelHeaders headers, Type type) {
    if (isUnsupportedType(type)) {
      return false;
    }
    return supportsContentType(headers) || supportsAcceptHeader(headers);
  }

  private boolean isUnsupportedType(Type type) {
    return type == String.class || type == byte[].class || type == InputStream.class;
  }

  private boolean supportsContentType(KestrelHeaders headers) {
    return headers.contentType().map(ct -> ct.contains(CONTENT_TYPE_JSON)).orElse(false);
  }

  private boolean supportsAcceptHeader(KestrelHeaders headers) {
    if (!headers.contains("Accept")) {
      return false;
    }
    return headers.all("Accept").stream()
        .anyMatch(s -> s.contains(CONTENT_TYPE_JSON) || s.contains("*/*"));
  }
}
