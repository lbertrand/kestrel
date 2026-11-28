package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import io.kestrel.Config;
import io.kestrel.ConfigRouteProvider;
import io.kestrel.ExceptionMapper;
import io.kestrel.Kestrel;
import io.kestrel.KestrelFilter;
import io.kestrel.LifecycleComponent;
import io.kestrel.RouteProvider;
import io.kestrel.Router;

import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class HelidonKestrelBuilderTest {

  private static final KestrelFilter NOOP_FILTER = (req, res, chain) -> chain.next();
  private static final RouteProvider NOOP_PROVIDER = router -> {};
  private static final LifecycleComponent NOOP_COMPONENT =
      new LifecycleComponent() {
        @Override
        public void start() {}

        @Override
        public void stop(Duration timeout) {}
      };
  private static final HelidonServerFeature NOOP_FEATURE = () -> null;

  @Test
  void testBuild() {
    var builder = new HelidonKestrelBuilder();
    var kestrel = builder.build();
    assertThat(kestrel).isInstanceOf(HelidonKestrel.class);
  }

  @Test
  void testConfigurationMethods() {
    var builder = new HelidonKestrelBuilder();
    builder
        .port(8081)
        .host("0.0.0.0")
        .shutdownTimeout(Duration.ofSeconds(10))
        .filter(NOOP_FILTER)
        .routes(NOOP_PROVIDER)
        .addComponent(NOOP_COMPONENT)
        .feature(NOOP_FEATURE);

    assertThat(builder.build()).isInstanceOf(HelidonKestrel.class);
  }

  private static class TestBuilder extends HelidonKestrelBuilder {
    void verifyState(
        int expectedPort,
        String expectedHost,
        Duration expectedTimeout,
        int expectedFilters,
        int expectedProviders,
        int expectedComponents,
        int expectedFeatures) {
      assertThat(port).isEqualTo(expectedPort);
      assertThat(host).isEqualTo(expectedHost);
      assertThat(shutdownTimeout).isEqualTo(expectedTimeout);
      assertThat(filters).hasSize(expectedFilters);
      assertThat(routeProviders).hasSize(expectedProviders);
      assertThat(components).hasSize(expectedComponents);
      assertThat(serverFeatures).hasSize(expectedFeatures);
    }

    int routeProviderCount() {
      return routeProviders.size();
    }

    RouteProvider firstRouteProvider() {
      return routeProviders.getFirst();
    }
  }

  @Test
  void testConfigurationMethodsViaSubclass() {
    var builder = new TestBuilder();
    builder
        .port(8081)
        .host("0.0.0.0")
        .shutdownTimeout(Duration.ofSeconds(10))
        .filter(NOOP_FILTER)
        .routes(NOOP_PROVIDER)
        .addComponent(NOOP_COMPONENT)
        .feature(NOOP_FEATURE);

    builder.verifyState(8081, "0.0.0.0", Duration.ofSeconds(10), 1, 1, 1, 1);
  }

  @Test
  void testStart() {
    AtomicInteger started = new AtomicInteger();
    Kestrel fake =
        new Kestrel() {
          @Override
          public void start() {
            started.incrementAndGet();
          }

          @Override
          public void start(int port) {}

          @Override
          public void stop() {}

          @Override
          public int actualPort() {
            return 0;
          }
        };
    var builder =
        new HelidonKestrelBuilder() {
          @Override
          public Kestrel build() {
            return fake;
          }
        };

    Kestrel kestrel = builder.start();
    assertThat(kestrel).isSameAs(fake);
    assertThat(started.get()).isEqualTo(1);
  }

  @Test
  void testExceptionRegistrationAndNullValidation() {
    var builder = new HelidonKestrelBuilder();
    ExceptionMapper mapper = (t, req, res) -> false;

    builder
        .exception(IllegalStateException.class, (ex, req, res) -> res.status(409))
        .exceptionMapper(mapper);

    assertThat(builder.build()).isInstanceOf(HelidonKestrel.class);

    assertThatThrownBy(() -> builder.exception(null, (ex, req, res) -> {}))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> builder.exception(IllegalStateException.class, null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> builder.exceptionMapper(null))
        .isInstanceOf(NullPointerException.class);
  }

  @Test
  void testConfigAndConfigRouteProvider() {
    var builder = new TestBuilder();
    Config customConfig = Config.fromMap(Map.of("app.name", "kestrel"));
    builder
        .config(customConfig)
        .routes(
            (router, cfg) ->
                router.get("/name", (req, res) -> res.ok(cfg.getString("app.name").orElse(""))));

    assertThat(builder.build()).isInstanceOf(HelidonKestrel.class);
    assertThat(builder.routeProviderCount()).isEqualTo(1);

    // Exercise default configure(Router) fallback on the ConfigRouteProvider adapter
    Router fallbackRouter = new Router();
    builder.firstRouteProvider().configure(fallbackRouter);
    assertThat(fallbackRouter.getRoutes()).hasSize(1);

    assertThatThrownBy(() -> builder.config(null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> builder.routes((ConfigRouteProvider) null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> builder.routes((RouteProvider) null))
        .isInstanceOf(NullPointerException.class);
  }
}
