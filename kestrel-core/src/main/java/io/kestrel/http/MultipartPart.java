package io.kestrel.http;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

/** Immutable representation of a single part within a {@code multipart/form-data} request. */
public final class MultipartPart {

  private final String name;
  private final @Nullable String filename;
  private final @Nullable String contentType;
  private final byte[] content;

  MultipartPart(
      String name, @Nullable String filename, @Nullable String contentType, byte[] content) {
    this.name = Objects.requireNonNull(name, "name must not be null");
    this.filename = filename;
    this.contentType = contentType;
    this.content = Objects.requireNonNull(content, "content must not be null").clone();
  }

  /** Returns the form field name from {@code Content-Disposition}. */
  public String name() {
    return name;
  }

  /** Returns the uploaded filename if present, or {@code null} for plain form fields. */
  public @Nullable String filename() {
    return filename;
  }

  /** Returns the part's {@code Content-Type} header value, or {@code null} if omitted. */
  public @Nullable String contentType() {
    return contentType;
  }

  /** Returns the byte length of this part's content. */
  public long size() {
    return content.length;
  }

  /** Returns a defensive copy of the part's raw bytes. */
  public byte[] bytes() {
    return content.clone();
  }

  /** Decodes this part's content as a UTF-8 string. */
  public String asString() {
    return new String(content, StandardCharsets.UTF_8);
  }

  /** Returns a fresh {@link InputStream} over this part's content. */
  public InputStream inputStream() {
    return new ByteArrayInputStream(content);
  }
}
