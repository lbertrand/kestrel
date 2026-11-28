package io.kestrel.testing;

import java.io.IOException;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;

import io.kestrel.Kestrel;

import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.ExecutableInvoker;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.TestInstances;
import org.junit.jupiter.api.parallel.ExecutionMode;

@org.jspecify.annotations.NullUnmarked
final class TestingFakes {

  private TestingFakes() {}

  static final class FakeHttpClient extends HttpClient {
    private final List<HttpRequest> sentRequests = new ArrayList<>();
    private HttpResponse<String> nextResponse = new FakeHttpResponse<>(200, "");
    private IOException failure;

    FakeHttpClient failing(IOException failure) {
      this.failure = failure;
      return this;
    }

    List<HttpRequest> sentRequests() {
      return sentRequests;
    }

    @Override
    public Optional<CookieHandler> cookieHandler() {
      return Optional.empty();
    }

    @Override
    public Optional<Duration> connectTimeout() {
      return Optional.empty();
    }

    @Override
    public Redirect followRedirects() {
      return Redirect.NEVER;
    }

    @Override
    public Optional<ProxySelector> proxy() {
      return Optional.empty();
    }

    @Override
    public SSLContext sslContext() {
      return null;
    }

    @Override
    public SSLParameters sslParameters() {
      return new SSLParameters();
    }

    @Override
    public Optional<Authenticator> authenticator() {
      return Optional.empty();
    }

    @Override
    public Version version() {
      return Version.HTTP_1_1;
    }

    @Override
    public Optional<Executor> executor() {
      return Optional.empty();
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> HttpResponse<T> send(
        HttpRequest request, HttpResponse.BodyHandler<T> responseBodyHandler) throws IOException {
      sentRequests.add(request);
      if (failure != null) {
        throw failure;
      }
      return (HttpResponse<T>) nextResponse;
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(
        HttpRequest request, HttpResponse.BodyHandler<T> responseBodyHandler) {
      throw new UnsupportedOperationException();
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(
        HttpRequest request,
        HttpResponse.BodyHandler<T> responseBodyHandler,
        HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
      throw new UnsupportedOperationException();
    }
  }

  static final class FakeHttpResponse<T> implements HttpResponse<T> {
    private int statusCode;
    private HttpHeaders headers = HttpHeaders.of(Map.of(), (k, v) -> true);
    private T body;

    FakeHttpResponse(int statusCode, T body) {
      this.statusCode = statusCode;
      this.body = body;
    }

    FakeHttpResponse<T> statusCode(int statusCode) {
      this.statusCode = statusCode;
      return this;
    }

    FakeHttpResponse<T> headers(HttpHeaders headers) {
      this.headers = headers;
      return this;
    }

    FakeHttpResponse<T> body(T body) {
      this.body = body;
      return this;
    }

    @Override
    public int statusCode() {
      return statusCode;
    }

    @Override
    public HttpRequest request() {
      return null;
    }

    @Override
    public Optional<HttpResponse<T>> previousResponse() {
      return Optional.empty();
    }

    @Override
    public HttpHeaders headers() {
      return headers;
    }

    @Override
    public T body() {
      return body;
    }

    @Override
    public Optional<SSLSession> sslSession() {
      return Optional.empty();
    }

    @Override
    public URI uri() {
      return URI.create("http://localhost");
    }

    @Override
    public HttpClient.Version version() {
      return HttpClient.Version.HTTP_1_1;
    }
  }

  static final class FakeKestrel implements Kestrel {
    private int port;
    private int startCalls;
    private int stopCalls;

    FakeKestrel(int port) {
      this.port = port;
    }

    int startCalls() {
      return startCalls;
    }

    int stopCalls() {
      return stopCalls;
    }

    @Override
    public void start() {
      startCalls++;
    }

    @Override
    public void start(int port) {
      startCalls++;
    }

    @Override
    public void stop() {
      stopCalls++;
    }

    @Override
    public int actualPort() {
      return port;
    }
  }

  static final class FakeStore implements ExtensionContext.Store {
    private final Map<Object, Object> values = new LinkedHashMap<>();

    @Override
    public Object get(Object key) {
      return values.get(key);
    }

    @Override
    public <V> V get(Object key, Class<V> requiredType) {
      return requiredType.cast(values.get(key));
    }

    @Override
    @SuppressWarnings("unchecked")
    public <K, V> Object getOrComputeIfAbsent(
        K key, Function<? super K, ? extends V> defaultCreator) {
      return values.computeIfAbsent(key, k -> defaultCreator.apply((K) k));
    }

    @Override
    public <K, V> Object computeIfAbsent(K key, Function<? super K, ? extends V> defaultCreator) {
      return getOrComputeIfAbsent(key, defaultCreator);
    }

    @Override
    public <K, V> V getOrComputeIfAbsent(
        K key, Function<? super K, ? extends V> defaultCreator, Class<V> requiredType) {
      return requiredType.cast(getOrComputeIfAbsent(key, defaultCreator));
    }

    @Override
    public <K, V> V computeIfAbsent(
        K key, Function<? super K, ? extends V> defaultCreator, Class<V> requiredType) {
      return requiredType.cast(getOrComputeIfAbsent(key, defaultCreator));
    }

    @Override
    public void put(Object key, Object value) {
      values.put(key, value);
    }

    @Override
    public Object remove(Object key) {
      return values.remove(key);
    }

    @Override
    public <V> V remove(Object key, Class<V> requiredType) {
      return requiredType.cast(values.remove(key));
    }
  }

  static final class FakeExtensionContext implements ExtensionContext {
    private final FakeStore store = new FakeStore();
    private Class<?> testClass = Object.class;
    private AnnotatedElement element = Object.class;

    FakeExtensionContext testClass(Class<?> testClass) {
      this.testClass = testClass;
      this.element = testClass;
      return this;
    }

    FakeStore store() {
      return store;
    }

    @Override
    public Optional<ExtensionContext> getParent() {
      return Optional.empty();
    }

    @Override
    public ExtensionContext getRoot() {
      return this;
    }

    @Override
    public String getUniqueId() {
      return "fake-id";
    }

    @Override
    public String getDisplayName() {
      return "fake";
    }

    @Override
    public Set<String> getTags() {
      return Set.of();
    }

    @Override
    public Optional<AnnotatedElement> getElement() {
      return Optional.ofNullable(element);
    }

    @Override
    public Optional<Class<?>> getTestClass() {
      return Optional.ofNullable(testClass);
    }

    @Override
    public List<Class<?>> getEnclosingTestClasses() {
      return List.of();
    }

    @Override
    public Optional<TestInstance.Lifecycle> getTestInstanceLifecycle() {
      return Optional.empty();
    }

    @Override
    public Optional<Object> getTestInstance() {
      return Optional.empty();
    }

    @Override
    public Optional<TestInstances> getTestInstances() {
      return Optional.empty();
    }

    @Override
    public Optional<Method> getTestMethod() {
      return Optional.empty();
    }

    @Override
    public Optional<Throwable> getExecutionException() {
      return Optional.empty();
    }

    @Override
    public Optional<String> getConfigurationParameter(String key) {
      return Optional.empty();
    }

    @Override
    public <T> Optional<T> getConfigurationParameter(
        String key, Function<? super String, ? extends T> transformer) {
      return Optional.empty();
    }

    @Override
    public void publishReportEntry(Map<String, String> map) {}

    @Override
    public void publishFile(
        String name,
        org.junit.jupiter.api.MediaType mediaType,
        org.junit.jupiter.api.function.ThrowingConsumer<java.nio.file.Path> action) {}

    @Override
    public void publishDirectory(
        String name, org.junit.jupiter.api.function.ThrowingConsumer<java.nio.file.Path> action) {}

    @Override
    public ExtensionContext.Store getStore(Namespace namespace) {
      return store;
    }

    @Override
    public ExtensionContext.Store getStore(StoreScope scope, Namespace namespace) {
      return store;
    }

    @Override
    public ExecutionMode getExecutionMode() {
      return ExecutionMode.SAME_THREAD;
    }

    @Override
    public ExecutableInvoker getExecutableInvoker() {
      return null;
    }
  }

  static final class FakeParameterContext implements ParameterContext {
    private final Parameter parameter;

    FakeParameterContext(Parameter parameter) {
      this.parameter = parameter;
    }

    @Override
    public Parameter getParameter() {
      return parameter;
    }

    @Override
    public int getIndex() {
      return 0;
    }

    @Override
    public Optional<Object> getTarget() {
      return Optional.empty();
    }
  }
}
