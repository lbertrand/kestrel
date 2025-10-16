package io.kestrel.helidon;

import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Optional;

import io.kestrel.http.KestrelHeaders;

import io.helidon.common.GenericType;
import io.helidon.common.Weighted;
import io.helidon.http.HeaderNames;
import io.helidon.http.Headers;
import io.helidon.http.WritableHeaders;
import io.helidon.http.media.EntityReader;
import io.helidon.http.media.EntityWriter;
import io.helidon.http.media.MediaSupport;

public class HelidonMediaSupportAdapter implements MediaSupport, Weighted {

  private final io.kestrel.media.MediaSupport delegate;

  public HelidonMediaSupportAdapter(io.kestrel.media.MediaSupport delegate) {
    this.delegate = delegate;
  }

  @Override
  public double weight() {
    if (delegate instanceof Weighted weighted) {
      return weighted.weight();
    }
    return Weighted.DEFAULT_WEIGHT;
  }

  @Override
  public String name() {
    return delegate.name();
  }

  @Override
  public String type() {
    return "kestrel-adapter";
  }

  @Override
  public <T> ReaderResponse<T> reader(GenericType<T> type, Headers requestHeaders) {
    return reader(type, requestHeaders, requestHeaders);
  }

  @Override
  public <T> ReaderResponse<T> reader(
      GenericType<T> type, Headers requestHeaders, Headers responseHeaders) {
    KestrelHeaders kestrelHeaders = new HelidonHeadersAdapter(requestHeaders);
    if (delegate.supports(kestrelHeaders, type.type())) {
      return new ReaderResponse<>(
          SupportLevel.SUPPORTED, () -> new AdapterReader<>(delegate, type.type()));
    }
    return ReaderResponse.unsupported();
  }

  @Override
  public <T> WriterResponse<T> writer(GenericType<T> type, WritableHeaders<?> responseHeaders) {
    // If we only have response headers, we pass them but delegate might expect request headers
    // (Accept).
    // We treat response headers as "context".
    KestrelHeaders kestrelHeaders = new HelidonHeadersAdapter(responseHeaders);
    if (delegate.supports(kestrelHeaders, type.type())) {
      return new WriterResponse<>(
          SupportLevel.COMPATIBLE, () -> new AdapterWriter<>(delegate, type.type()));
    }
    return WriterResponse.unsupported();
  }

  @Override
  public <T> WriterResponse<T> writer(
      GenericType<T> type, Headers requestHeaders, WritableHeaders<?> responseHeaders) {
    KestrelHeaders kestrelHeaders = new HelidonHeadersAdapter(requestHeaders);
    if (delegate.supports(kestrelHeaders, type.type())) {
      return new WriterResponse<>(
          SupportLevel.SUPPORTED, () -> new AdapterWriter<>(delegate, type.type()));
    }
    return WriterResponse.unsupported();
  }

  private static class HelidonHeadersAdapter implements KestrelHeaders {
    private final Headers headers;

    HelidonHeadersAdapter(Headers headers) {
      this.headers = headers;
    }

    @Override
    public Optional<String> first(String name) {
      return headers.first(HeaderNames.create(name));
    }

    @Override
    public List<String> all(String name) {
      return headers.all(HeaderNames.create(name), List::of);
    }

    @Override
    public boolean contains(String name) {
      return headers.contains(HeaderNames.create(name));
    }
  }

  private static class AdapterReader<T> implements EntityReader<T> {
    private final io.kestrel.media.MediaSupport delegate;
    private final Type type;

    AdapterReader(io.kestrel.media.MediaSupport delegate, Type type) {
      this.delegate = delegate;
      this.type = type;
    }

    @Override
    public T read(GenericType<T> type, InputStream stream, Headers headers) {
      return read(type, stream, headers, headers);
    }

    @Override
    public T read(GenericType<T> type, InputStream stream, Headers reqHeaders, Headers resHeaders) {
      return delegate.read(stream, this.type, new HelidonHeadersAdapter(reqHeaders));
    }
  }

  private static class AdapterWriter<T> implements EntityWriter<T> {
    private final io.kestrel.media.MediaSupport delegate;
    private final Type type;

    AdapterWriter(io.kestrel.media.MediaSupport delegate, Type type) {
      this.delegate = delegate;
      this.type = type;
    }

    @Override
    public void write(
        GenericType<T> type, T object, OutputStream stream, WritableHeaders<?> headers) {
      delegate.write(stream, object, this.type, new HelidonHeadersAdapter(headers));
    }

    @Override
    public void write(
        GenericType<T> type,
        T object,
        OutputStream stream,
        Headers reqHeaders,
        WritableHeaders<?> resHeaders) {
      delegate.write(stream, object, this.type, new HelidonHeadersAdapter(reqHeaders));
    }
  }
}
