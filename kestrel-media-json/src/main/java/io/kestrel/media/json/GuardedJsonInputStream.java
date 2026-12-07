package io.kestrel.media.json;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

import io.kestrel.exception.MediaMappingException;
import io.kestrel.exception.PayloadTooLargeException;

/**
 * Streaming {@link InputStream} decorator enforcing maximum JSON byte size and bracket/brace
 * nesting depth outside string literals before Avaje JsonB parses or skips nested structures.
 */
final class GuardedJsonInputStream extends FilterInputStream {

  private final int maxPayloadBytes;
  private final int maxNestingDepth;
  private int bytesRead;
  private int depth;
  private boolean inString;
  private boolean escaped;

  GuardedJsonInputStream(InputStream in, int maxPayloadBytes, int maxNestingDepth) {
    super(Objects.requireNonNull(in, "in must not be null"));
    this.maxPayloadBytes = maxPayloadBytes;
    this.maxNestingDepth = maxNestingDepth;
  }

  @Override
  public int read() throws IOException {
    int b = super.read();
    if (b >= 0) {
      accountBytes(1);
      inspectByte((byte) b);
    }
    return b;
  }

  @Override
  public int read(byte[] b, int off, int len) throws IOException {
    int n = super.read(b, off, len);
    if (n > 0) {
      accountBytes(n);
      int end = off + n;
      for (int i = off; i < end; i++) {
        inspectByte(b[i]);
      }
    }
    return n;
  }

  private void accountBytes(int count) {
    if (count > maxPayloadBytes - bytesRead) {
      throw new PayloadTooLargeException(
          "JSON payload exceeds maximum size of " + maxPayloadBytes + " bytes", maxPayloadBytes);
    }
    bytesRead += count;
  }

  private void inspectByte(byte raw) {
    if (inString) {
      if (escaped) {
        escaped = false;
      } else if (raw == '\\') {
        escaped = true;
      } else if (raw == '"') {
        inString = false;
      }
      return;
    }
    switch (raw) {
      case '"' -> inString = true;
      case '{', '[' -> {
        depth++;
        if (depth > maxNestingDepth) {
          throw new MediaMappingException(
              "JSON nesting depth exceeds maximum of " + maxNestingDepth);
        }
      }
      case '}', ']' -> {
        if (depth > 0) {
          depth--;
        }
      }
      default -> {
        // Other JSON token bytes do not affect nesting depth.
      }
    }
  }
}
