package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import io.kestrel.Kestrel;
import io.kestrel.KestrelApplication;
import io.kestrel.KestrelFilter;
import io.kestrel.LifecycleComponent;
import io.kestrel.RouteProvider;
import io.kestrel.ServerFeature;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
@org.jspecify.annotations.NullUnmarked
class HelidonKestrelTest {

  @Mock private LifecycleComponent component;

  private HelidonKestrel kestrel;

  @BeforeEach
  void setUp() {
    var port = Optional.of(0); // Use port 0 to avoid conflicts
    var host = Optional.of("localhost");
    var shutdownTimeout = Optional.<Duration>empty();
    var routeProviders = Collections.<RouteProvider>emptyList();
    var filters = Collections.<KestrelFilter>emptyList();
    var components = List.of(component);
    var serverFeatures = Collections.<ServerFeature>emptyList();

    kestrel =
        new HelidonKestrel(
            port, host, shutdownTimeout, routeProviders, filters, components, serverFeatures);
  }

  @Test
  void testStartAndStop() {
    kestrel.start();
    verify(component, times(1)).start();

    kestrel.stop();
    verify(component, times(1)).stop(any());
  }

  @Test
  void testWithRoutes() {
    var port = Optional.of(0);
    var host = Optional.of("localhost");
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
            port, host, Optional.empty(), List.of(routeProvider), List.of(), List.of(), List.of());

    k.start();
    assertThat(k.actualPort()).isGreaterThan(0);
    k.stop();
  }

  @Test
  void testWithValidServerFeature() {
    var port = Optional.of(0);
    var host = Optional.of("localhost");

    HelidonServerFeature mockFeature = mock(HelidonServerFeature.class);
    when(mockFeature.helidonFeature())
        .thenReturn(mock(io.helidon.webserver.spi.ServerFeature.class));

    HelidonKestrel k =
        new HelidonKestrel(
            port, host, Optional.empty(), List.of(), List.of(), List.of(), List.of(mockFeature));

    k.start();
    k.stop();
    verify(mockFeature).helidonFeature();
  }

  @Test
  void shouldThrowOnUnknownServerFeature() {
    var port = Optional.of(0);
    var host = Optional.of("localhost");
    var shutdownTimeout = Optional.<Duration>empty();
    var routeProviders = List.<RouteProvider>of();
    var filters = List.<KestrelFilter>of();
    var components = List.<LifecycleComponent>of();

    // Use a non-Helidon ServerFeature
    ServerFeature unknownFeature = new ServerFeature() {};
    var serverFeatures = List.of(unknownFeature);

    HelidonKestrel k =
        new HelidonKestrel(
            port, host, shutdownTimeout, routeProviders, filters, components, serverFeatures);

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
    Kestrel expected = mock(Kestrel.class);
    KestrelApplication app = () -> expected;
    assertThat(app.createApp(Set.of(String.class), Map.of())).isSameAs(expected);
  }
}
