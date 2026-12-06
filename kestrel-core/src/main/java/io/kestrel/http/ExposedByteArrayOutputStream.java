package io.kestrel.http;

import java.io.ByteArrayOutputStream;

/**
 * Package-private {@link ByteArrayOutputStream} exposing its backing buffer and active length
 * without copying, and avoiding {@code synchronized} methods for virtual-thread friendliness.
 */
final class ExposedByteArrayOutputStream extends ByteArrayOutputStream {

  ExposedByteArrayOutputStream() {
    super(256);
  }

  ExposedByteArrayOutputStream(int initialCapacity) {
    super(initialCapacity);
  }

  byte[] rawBuffer() {
    return buf;
  }

  int length() {
    return count;
  }

  @Override
  public void write(int b) {
    super.write(b);
  }

  @Override
  public void write(byte[] b, int off, int len) {
    super.write(b, off, len);
  }

  @Override
  public byte[] toByteArray() {
    return super.toByteArray();
  }
}
