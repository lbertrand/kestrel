package io.kestrel.http;

import java.io.OutputStream;
import java.nio.charset.Charset;
import java.util.Arrays;
import java.util.Objects;

/**
 * Package-private unsynchronized {@link OutputStream} exposing its backing buffer and active length
 * without copying, avoiding {@code synchronized} monitors for virtual-thread friendliness.
 */
final class ExposedByteArrayOutputStream extends OutputStream {

  private byte[] buf;
  private int count;

  ExposedByteArrayOutputStream() {
    this(256);
  }

  ExposedByteArrayOutputStream(int initialCapacity) {
    if (initialCapacity < 0) {
      throw new IllegalArgumentException("Negative initial capacity: " + initialCapacity);
    }
    this.buf = new byte[initialCapacity];
  }

  byte[] rawBuffer() {
    return buf;
  }

  int length() {
    return count;
  }

  void reset() {
    count = 0;
  }

  void writeBytes(byte[] bytes) {
    write(bytes, 0, bytes.length);
  }

  String toString(Charset charset) {
    return new String(buf, 0, count, charset);
  }

  byte[] toByteArray() {
    return Arrays.copyOf(buf, count);
  }

  @Override
  public void write(int b) {
    ensureCapacity(count + 1);
    buf[count++] = (byte) b;
  }

  @Override
  public void write(byte[] b, int off, int len) {
    Objects.checkFromIndexSize(off, len, b.length);
    if (len == 0) {
      return;
    }
    ensureCapacity(count + len);
    System.arraycopy(b, off, buf, count, len);
    count += len;
  }

  private void ensureCapacity(int minCapacity) {
    if (minCapacity > buf.length) {
      int newCapacity = Math.max(buf.length << 1, minCapacity);
      if (newCapacity < 0) {
        newCapacity = minCapacity;
      }
      buf = Arrays.copyOf(buf, newCapacity);
    }
  }
}
