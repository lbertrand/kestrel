package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.Kestrel;
import io.kestrel.KestrelApplication;
import io.kestrel.LifecycleComponent;
import io.kestrel.RouteProvider;
import io.kestrel.ServerFeature;

import io.helidon.webserver.spi.ServerFeature.ServerFeatureContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class HelidonKestrelTest {

  private RecordingLifecycle component;
  private HelidonKestrel kestrel;

  @BeforeEach
  void setUp() {
    component = new RecordingLifecycle();
    kestrel =
        new HelidonKestrel(
            Optional.of(0),
            Optional.of("localhost"),
            Optional.empty(),
            Collections.emptyList(),
            Collections.emptyList(),
            List.of(component),
            Collections.emptyList());
  }

  @Test
  void testStartAndStop() {
    kestrel.start();
    assertThat(component.starts.get()).isEqualTo(1);

    kestrel.stop();
    assertThat(component.stops.get()).isEqualTo(1);
  }

  @Test
  void testWithRoutes() {
    var routeProvider =
        (RouteProvider)
            r -> {
              r.get("/get", (req, res) -> res.ok("get"));
              r.post("/post", (req, res) -> res.ok("post"));
              r.put("/put", (req, res) -> res.ok("put"));
              r.delete("/delete", (req, res) -> res.ok("delete"));
              r.patch("/patch", (req, res) -> res.ok("patch"));
            };

    HelidonKestrel k =
        new HelidonKestrel(
            Optional.of(0),
            Optional.of("localhost"),
            Optional.empty(),
            List.of(routeProvider),
            List.of(),
            List.of(),
            List.of());

    k.start();
    assertThat(k.actualPort()).isGreaterThan(0);
    k.stop();
  }

  @Test
  void testWithValidServerFeature() {
    AtomicInteger calls = new AtomicInteger();
    AtomicInteger setupCalls = new AtomicInteger();
    io.helidon.webserver.spi.ServerFeature helidonSp =
        new io.helidon.webserver.spi.ServerFeature() {
          @Override
          public void setup(ServerFeatureContext featureContext) {
            setupCalls.incrementAndGet();
          }

          @Override
          public String name() {
            return "test-feature";
          }

          @Override
          public String type() {
            return "test";
          }
        };
    HelidonServerFeature feature =
        () -> {
          calls.incrementAndGet();
          return helidonSp;
        };

    HelidonKestrel k =
        new HelidonKestrel(
            Optional.of(0),
            Optional.of("localhost"),
            Optional.empty(),
            List.of(),
            List.of(),
            List.of(),
            List.of(feature));

    k.start();
    k.stop();
    assertThat(calls.get()).isEqualTo(1);
    assertThat(setupCalls.get()).isEqualTo(1);
  }

  @Test
  void shouldThrowOnUnknownServerFeature() {
    ServerFeature unknownFeature = new ServerFeature() {};
    HelidonKestrel k =
        new HelidonKestrel(
            Optional.of(0),
            Optional.of("localhost"),
            Optional.empty(),
            List.of(),
            List.of(),
            List.of(),
            List.of(unknownFeature));

    assertThatThrownBy(k::start)
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Unknown ServerFeature type");
  }

  @Test
  void shouldStopComponentsInReverseOrderAndAdaptAutoCloseable() {
    List<String> stopOrder = new ArrayList<>();
    LifecycleComponent first =
        new LifecycleComponent() {
          @Override
          public void start() {}

          @Override
          public void stop(Duration timeout) {
            stopOrder.add("first");
          }
        };
    AtomicBoolean closed = new AtomicBoolean(false);
    LifecycleComponent second =
        LifecycleComponent.fromCloseable(
            () -> {
              closed.set(true);
              stopOrder.add("second");
            });

    HelidonKestrel k =
        new HelidonKestrel(
            Optional.of(0),
            Optional.of("localhost"),
            Optional.empty(),
            List.of(),
            List.of(),
            List.of(first, second),
            List.of());
    k.start();
    k.stop();

    assertThat(closed).isTrue();
    assertThat(stopOrder).containsExactly("second", "first");

    LifecycleComponent failing =
        LifecycleComponent.fromCloseable(
            () -> {
              throw new Exception("boom");
            });
    failing.start();
    assertThatThrownBy(() -> failing.stop(Duration.ofSeconds(1)))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("Failed to close lifecycle resource");
    assertThatThrownBy(() -> LifecycleComponent.fromCloseable(null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void kestrelApplicationDefaultTestMethodDelegatesToCreateApp() {
    Kestrel expected = new StubKestrel();
    KestrelApplication app = () -> expected;
    assertThat(app.createApp(Set.of(String.class), Map.of())).isSameAs(expected);
  }

  @Test
  void doubleStartThrowsAndFailingStopContinuesCleanup() {
    RecordingLifecycle first = new RecordingLifecycle();
    LifecycleComponent throwingOnStop =
        new LifecycleComponent() {
          @Override
          public void start() {}

          @Override
          public void stop(Duration timeout) {
            throw new IllegalStateException("stop failed");
          }
        };
    Kestrel server =
        Kestrel.create().port(0).addComponent(first).addComponent(throwingOnStop).start();
    try {
      assertThatThrownBy(() -> server.start(0)).isInstanceOf(IllegalStateException.class);
    } finally {
      server.stop();
    }
    assertThat(first.stops.get()).isEqualTo(1);
  }

  @Test
  void partialStartupFailureRollsBackStartedComponents() {
    RecordingLifecycle first = new RecordingLifecycle();
    LifecycleComponent failingSecond =
        new LifecycleComponent() {
          @Override
          public void start() {
            throw new IllegalStateException("start failed");
          }

          @Override
          public void stop(Duration timeout) {}
        };
    var builder = Kestrel.create().port(0).addComponent(first).addComponent(failingSecond);
    assertThatThrownBy(builder::start)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("start failed");
    assertThat(first.starts.get()).isEqualTo(1);
    assertThat(first.stops.get()).isEqualTo(1);
  }

  @Test
  void smallMediaWriterEmitsContentLengthAndLargeSpillsCleanly() throws Exception {
    io.kestrel.media.MediaWriter<String> writer =
        new io.kestrel.media.MediaWriter<>() {
          @Override
          public String contentType() {
            return "application/json";
          }

          @Override
          public void write(String value, java.io.OutputStream out) {
            try {
              out.write(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (java.io.IOException e) {
              throw new IllegalStateException(e);
            }
          }
        };

    String smallPayload = "{\"ok\":true}";
    String largePayload = "\"" + "a".repeat(70_000) + "\"";
    Kestrel server =
        Kestrel.create()
            .port(0)
            .routes(
                router -> {
                  router.get("/small", (req, res) -> res.ok(smallPayload, writer));
                  router.get("/large", (req, res) -> res.ok(largePayload, writer));
                  router.get(
                      "/fail",
                      (req, res) ->
                          res.ok(
                              "x",
                              new io.kestrel.media.MediaWriter<>() {
                                @Override
                                public String contentType() {
                                  return "application/json";
                                }

                                @Override
                                public void write(String value, java.io.OutputStream out) {
                                  throw new IllegalArgumentException("bad-serialization");
                                }
                              }));
                })
            .start();
    try (var http = java.net.http.HttpClient.newHttpClient()) {
      var base = java.net.URI.create("http://localhost:" + server.actualPort());
      var smallRes =
          http.send(
              java.net.http.HttpRequest.newBuilder(base.resolve("/small")).GET().build(),
              java.net.http.HttpResponse.BodyHandlers.ofString());
      assertThat(smallRes.statusCode()).isEqualTo(200);
      assertThat(smallRes.body()).isEqualTo(smallPayload);
      assertThat(smallRes.headers().firstValue("Content-Length"))
          .hasValue(String.valueOf(smallPayload.length()));
      assertThat(smallRes.headers().firstValue("Transfer-Encoding")).isEmpty();

      var largeRes =
          http.send(
              java.net.http.HttpRequest.newBuilder(base.resolve("/large")).GET().build(),
              java.net.http.HttpResponse.BodyHandlers.ofString());
      assertThat(largeRes.statusCode()).isEqualTo(200);
      assertThat(largeRes.body()).isEqualTo(largePayload);

      var failRes =
          http.send(
              java.net.http.HttpRequest.newBuilder(base.resolve("/fail")).GET().build(),
              java.net.http.HttpResponse.BodyHandlers.ofString());
      assertThat(failRes.statusCode()).isEqualTo(400);
    } finally {
      server.stop();
    }
  }

  private static final class RecordingLifecycle implements LifecycleComponent {
    final AtomicInteger starts = new AtomicInteger();
    final AtomicInteger stops = new AtomicInteger();

    @Override
    public void start() {
      starts.incrementAndGet();
    }

    @Override
    public void stop(Duration timeout) {
      stops.incrementAndGet();
    }
  }

  private static final class StubKestrel implements Kestrel {
    @Override
    public void start() {}

    @Override
    public void start(int port) {}

    @Override
    public void stop() {}

    @Override
    public int actualPort() {
      return 0;
    }
  }
}
