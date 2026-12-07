package io.kestrel.aot.features.httpclient;

import static com.google.testing.compile.CompilationSubject.assertThat;
import static com.google.testing.compile.Compiler.javac;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import javax.tools.JavaFileObject;
import javax.tools.StandardLocation;

import io.kestrel.aot.core.KestrelAotProcessor;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class HttpClientResilienceAotTest {

  @Test
  void generatesInterfaceAndMethodResilienceForConfigPrefixAndBaseUrlClients() throws IOException {
    JavaFileObject clients =
        JavaFileObjects.forSourceString(
            "com.example.ResilientClients",
            """
            package com.example;

            import io.kestrel.aot.annotations.Bulkhead;
            import io.kestrel.aot.annotations.Get;
            import io.kestrel.aot.annotations.PathParam;
            import io.kestrel.aot.annotations.Post;
            import io.kestrel.aot.httpclient.CircuitBreaker;
            import io.kestrel.aot.httpclient.HttpClient;
            import io.kestrel.aot.httpclient.Retry;
            import io.kestrel.aot.httpclient.Timeout;

            public class ResilientClients {

              @HttpClient(configPrefix = "payments")
              @Timeout("PT3S")
              @Retry(maxAttempts = 4, initialBackoff = "PT0.05S", maxBackoff = "PT1S")
              @CircuitBreaker(failureThreshold = 3, openDuration = "PT15S", halfOpenMaxCalls = 2)
              @Bulkhead(maxConcurrent = 10, maxWait = "PT0.1S")
              public interface PaymentsClient {
                @Get("/status/{id}")
                @Timeout("PT1S")
                @Bulkhead(maxConcurrent = 4)
                String status(@PathParam("id") String id);

                @Post("/charge")
                @Retry(maxAttempts = 2, retryNonIdempotent = true)
                String charge();
              }

              @HttpClient(baseUrl = "https://catalog.example.com")
              @Retry(statuses = {})
              @Timeout("PT2S")
              @CircuitBreaker(name = "custom-cb")
              @Bulkhead(maxConcurrent = 3)
              public interface CatalogClient {
                @Get("/items")
                String items();
              }
            }
            """);

    Compilation compilation = javac().withProcessors(new KestrelAotProcessor()).compile(clients);
    assertThat(compilation).succeeded();

    JavaFileObject paymentsImpl =
        compilation
            .generatedFile(
                StandardLocation.SOURCE_OUTPUT,
                "com.example",
                "ResilientClients_PaymentsClient_HttpClientImpl.java")
            .orElseThrow();
    String src = paymentsImpl.getCharContent(false).toString();
    assertThat(src).contains("applyConfig(config, \"payments\")");
    assertThat(src).contains("circuitBreaker(CircuitBreaker.builder(\"PaymentsClient\")");
    assertThat(src).contains("Bulkhead.of(\"PaymentsClient\", 10");
    assertThat(src).contains("kestrelReq.timeout(Duration.ofNanos(");
    assertThat(src).contains("kestrelReq.bulkhead(this.bulkhead_0)");
    assertThat(src).contains("kestrelReq.retryPolicy(RETRY_1)");
  }

  @Test
  void rejectsInvalidResilienceAttributesAtCompileTime() {
    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.httpclient.HttpClient;
        import io.kestrel.aot.httpclient.Retry;
        @HttpClient(baseUrl = "https://a.example")
        @Retry(maxAttempts = 0)
        public interface C { @Get("/x") String x(); }
        """,
        "@Retry maxAttempts must be >= 1");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.httpclient.HttpClient;
        import io.kestrel.aot.httpclient.Retry;
        @HttpClient(baseUrl = "https://a.example")
        @Retry(initialBackoff = "PT5S", maxBackoff = "PT1S")
        public interface C { @Get("/x") String x(); }
        """,
        "@Retry maxBackoff must be >= initialBackoff");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.httpclient.HttpClient;
        import io.kestrel.aot.httpclient.Retry;
        @HttpClient(baseUrl = "https://a.example")
        @Retry(jitter = 1.5)
        public interface C { @Get("/x") String x(); }
        """,
        "@Retry jitter must be in [0.0, 1.0]");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.httpclient.HttpClient;
        import io.kestrel.aot.httpclient.Retry;
        @HttpClient(baseUrl = "https://a.example")
        @Retry(statuses = {999})
        public interface C { @Get("/x") String x(); }
        """,
        "@Retry contains invalid HTTP status code");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.httpclient.CircuitBreaker;
        import io.kestrel.aot.httpclient.HttpClient;
        @HttpClient(baseUrl = "https://a.example")
        @CircuitBreaker(failureThreshold = 0)
        public interface C { @Get("/x") String x(); }
        """,
        "@CircuitBreaker failureThreshold must be >= 1");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.httpclient.HttpClient;
        import io.kestrel.aot.httpclient.Timeout;
        @HttpClient(baseUrl = "https://a.example")
        public interface C { @Get("/x") @Timeout("not-a-duration") String x(); }
        """,
        "@Timeout value must be a valid ISO-8601 duration");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.httpclient.HttpClient;
        import io.kestrel.aot.httpclient.Retry;
        @HttpClient(baseUrl = "https://a.example")
        @Retry(multiplier = 0.5)
        public interface C { @Get("/x") String x(); }
        """,
        "@Retry multiplier must be >= 1.0");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.httpclient.CircuitBreaker;
        import io.kestrel.aot.httpclient.HttpClient;
        @HttpClient(baseUrl = "https://a.example")
        @CircuitBreaker(halfOpenMaxCalls = 0)
        public interface C { @Get("/x") String x(); }
        """,
        "@CircuitBreaker halfOpenMaxCalls must be >= 1");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.Bulkhead;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.httpclient.HttpClient;
        @HttpClient(baseUrl = "https://a.example")
        @Bulkhead(maxConcurrent = 0)
        public interface C { @Get("/x") String x(); }
        """,
        "@Bulkhead maxConcurrent must be >= 1");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.Bulkhead;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.httpclient.HttpClient;
        @HttpClient(baseUrl = "https://a.example")
        @Bulkhead(maxConcurrent = 2, maxWait = "PT-1S")
        public interface C { @Get("/x") String x(); }
        """,
        "@Bulkhead maxWait must not be negative");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.httpclient.HttpClient;
        import io.kestrel.aot.httpclient.Timeout;
        @HttpClient(baseUrl = "https://a.example")
        @Timeout("PT0S")
        public interface C { @Get("/x") String x(); }
        """,
        "@Timeout value must be positive");

    assertError(
        """
        package com.example;
        import io.kestrel.aot.annotations.Get;
        import io.kestrel.aot.httpclient.HttpClient;
        import io.kestrel.aot.httpclient.Timeout;
        @HttpClient(baseUrl = "https://a.example")
        @Timeout(" ")
        public interface C { @Get("/x") String x(); }
        """,
        "@Timeout value must not be blank");
  }

  private static void assertError(String source, String expectedMessage) {
    Compilation compilation =
        javac()
            .withProcessors(new KestrelAotProcessor())
            .compile(JavaFileObjects.forSourceString("com.example.C", source));
    assertThat(compilation).failed();
    assertThat(compilation).hadErrorContaining(expectedMessage);
  }
}
