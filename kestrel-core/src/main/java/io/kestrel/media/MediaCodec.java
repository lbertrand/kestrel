package io.kestrel.media;

/**
 * Bidirectional zero-reflection media codec combining {@link MediaReader} and {@link MediaWriter}.
 *
 * @param <T> The value type handled by this codec.
 */
public interface MediaCodec<T> extends MediaReader<T>, MediaWriter<T> {}
