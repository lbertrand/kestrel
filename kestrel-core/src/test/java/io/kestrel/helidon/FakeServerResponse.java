package io.kestrel.helidon;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import io.helidon.common.uri.UriQuery;
import io.helidon.http.Header;
import io.helidon.http.HeaderName;
import io.helidon.http.ServerResponseHeaders;
import io.helidon.http.ServerResponseTrailers;
import io.helidon.http.Status;
import io.helidon.webserver.http.ServerResponse;

@org.jspecify.annotations.NullUnmarked
final class FakeServerResponse implements ServerResponse {

  private Status status = Status.OK_200;
  private final ServerResponseHeaders responseHeaders = ServerResponseHeaders.create();
  private OutputStream outputStream = new ByteArrayOutputStream();
  private final List<String> sentStrings = new ArrayList<>();
  private int emptySendCount;
  private boolean sent;

  FakeServerResponse outputStream(OutputStream outputStream) {
    this.outputStream = outputStream;
    return this;
  }

  int statusCode() {
    return status.code();
  }

  List<String> sentStrings() {
    return sentStrings;
  }

  int emptySendCount() {
    return emptySendCount;
  }

  List<String> headerValues(String name) {
    var headerName = io.helidon.http.HeaderNames.create(name);
    return responseHeaders.contains(headerName)
        ? responseHeaders.all(headerName, List::of)
        : List.of();
  }

  boolean hasAnyHeader() {
    return responseHeaders.size() > 0;
  }

  @Override
  public ServerResponse status(Status status) {
    this.status = status;
    return this;
  }

  @Override
  public Status status() {
    return status;
  }

  @Override
  public ServerResponse header(HeaderName name, String... values) {
    responseHeaders.set(name, values);
    return this;
  }

  @Override
  public ServerResponse header(String name, String... values) {
    responseHeaders.set(io.helidon.http.HeaderNames.create(name), values);
    return this;
  }

  @Override
  public ServerResponse header(Header header) {
    responseHeaders.set(header);
    return this;
  }

  @Override
  public void send() {
    this.sent = true;
    this.emptySendCount++;
  }

  @Override
  public void send(byte[] bytes) {
    this.sent = true;
    sentStrings.add(new String(bytes, StandardCharsets.UTF_8));
  }

  @Override
  public void send(byte[] bytes, int position, int length) {
    this.sent = true;
    sentStrings.add(new String(bytes, position, length, StandardCharsets.UTF_8));
  }

  @Override
  public void send(Object object) {
    this.sent = true;
    sentStrings.add(String.valueOf(object));
  }

  @Override
  public boolean isSent() {
    return sent;
  }

  @Override
  public OutputStream outputStream() {
    return outputStream;
  }

  @Override
  public long bytesWritten() {
    return 0;
  }

  @Override
  public ServerResponse whenSent(Runnable action) {
    return this;
  }

  @Override
  public ServerResponse reroute(String path) {
    return this;
  }

  @Override
  public ServerResponse reroute(String path, UriQuery query) {
    return this;
  }

  @Override
  public ServerResponse next() {
    return this;
  }

  @Override
  public ServerResponseHeaders headers() {
    return responseHeaders;
  }

  @Override
  public ServerResponseTrailers trailers() {
    return ServerResponseTrailers.create();
  }

  @Override
  public void streamResult(String result) {}

  @Override
  public void streamFilter(UnaryOperator<OutputStream> filterFunction) {}
}
