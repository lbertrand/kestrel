package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import io.kestrel.Config;
import io.kestrel.Kestrel;

import org.junit.jupiter.api.Test;

class HelidonKestrelConfigWiringTest {

  private record DbConfig(String url, int poolSize, boolean ssl, Duration timeout) {
    static DbConfig read(Config config, String prefix) {
      Config db = config.prefixed(prefix);
      return new DbConfig(
          db.getString("url").orElseThrow(),
          db.getInt("pool-size").orElse(10),
          db.getBoolean("ssl").orElse(false),
          db.getDuration("timeout").orElse(Duration.ofSeconds(5)));
    }
  }

  @Test
  void bindsTypedConfigAtStartupAndPropagatesCustomConfigToRoutes() throws Exception {
    Config customConfig =
        Config.fromMap(
            Map.of(
                "app.db.url", "jdbc:postgresql://localhost/kestrel",
                "app.db.pool-size", "24",
                "app.db.ssl", "true",
                "app.db.timeout", "250ms",
                "app.greeting", "Hello Typesafe"));

    Kestrel server =
        Kestrel.create()
            .port(0)
            .config(customConfig)
            .routes(
                (router, cfg) -> {
                  DbConfig db = cfg.read("app.db", DbConfig::read);
                  router.get(
                      "/db",
                      (req, res) ->
                          res.ok(
                              db.url()
                                  + "|"
                                  + db.poolSize()
                                  + "|"
                                  + db.ssl()
                                  + "|"
                                  + db.timeout().toMillis()));
                  router.get(
                      "/greeting",
                      (req, res, reqCfg) ->
                          res.ok(reqCfg.getString("app.greeting").orElse("missing")));
                })
            .start();

    try {
      HttpClient client = HttpClient.newHttpClient();
      URI base = URI.create("http://localhost:" + server.actualPort());

      HttpResponse<String> dbRes =
          client.send(
              HttpRequest.newBuilder(base.resolve("/db")).GET().build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(dbRes.statusCode()).isEqualTo(200);
      assertThat(dbRes.body()).isEqualTo("jdbc:postgresql://localhost/kestrel|24|true|250");

      HttpResponse<String> greetingRes =
          client.send(
              HttpRequest.newBuilder(base.resolve("/greeting")).GET().build(),
              HttpResponse.BodyHandlers.ofString());
      assertThat(greetingRes.statusCode()).isEqualTo(200);
      assertThat(greetingRes.body()).isEqualTo("Hello Typesafe");
    } finally {
      server.stop();
    }
  }

  @Test
  void stopClosesAutoCloseableConfigSafely() {
    AtomicBoolean closed = new AtomicBoolean(false);
    AutoCloseableConfig closeable =
        new AutoCloseableConfig(
            () -> {
              closed.set(true);
            });
    Kestrel server =
        Kestrel.create()
            .port(0)
            .config(closeable)
            .routes(r -> r.get("/ping", (req, res) -> res.ok("pong")))
            .start();
    server.stop();
    assertThat(closed).isTrue();

    Kestrel throwingCloseServer =
        Kestrel.create()
            .port(0)
            .config(
                new AutoCloseableConfig(
                    () -> {
                      throw new IllegalStateException("close failure");
                    }))
            .routes(r -> r.get("/ping", (req, res) -> res.ok("pong")))
            .start();
    throwingCloseServer.stop();
  }

  private static final class AutoCloseableConfig implements Config, AutoCloseable {
    private final Runnable onClose;

    private AutoCloseableConfig(Runnable onClose) {
      this.onClose = onClose;
    }

    @Override
    public Optional<String> getString(String key) {
      return Optional.empty();
    }

    @Override
    public void close() {
      onClose.run();
    }
  }
}
