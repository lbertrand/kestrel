package io.kestrel.example.aot;

import java.time.Duration;
import java.util.List;

import io.kestrel.ConfigRef;
import io.kestrel.aot.annotations.ConfigPrefix;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Value;
import io.kestrel.json.Json;

/** Demonstrates startup-bound {@link ConfigPrefix} and live {@link ConfigRef} injection. */
@Path("/config")
public class ConfigRoutes {

  /** JSON response DTO exposing the bound {@link AppInfoConfig} values. */
  @Json
  public record AppInfoView(
      String name,
      int maxConnections,
      boolean debug,
      long timeoutMillis,
      List<String> tags,
      String region) {}

  private final AppInfoConfig appInfo;
  private final ConfigRef<AppInfoConfig> liveAppInfo;

  /**
   * Constructs {@link ConfigRoutes} with startup-bound and live-refreshing configuration.
   *
   * @param appInfo Static startup-bound configuration for {@code app.info.*}.
   * @param liveAppInfo Live-reloading configuration reference for {@code app.info.*}.
   */
  public ConfigRoutes(AppInfoConfig appInfo, ConfigRef<AppInfoConfig> liveAppInfo) {
    this.appInfo = appInfo;
    this.liveAppInfo = liveAppInfo;
  }

  @Get("/info")
  @Json
  public AppInfoView info() {
    return toView(appInfo);
  }

  @Get("/live")
  @Json
  public AppInfoView live() {
    return toView(liveAppInfo.get());
  }

  private AppInfoView toView(AppInfoConfig cfg) {
    return new AppInfoView(
        cfg.name(),
        cfg.maxConnections(),
        cfg.debug(),
        cfg.timeout().toMillis(),
        cfg.tags(),
        cfg.region().orElse("default"));
  }

  @Get("/value")
  public String valueTypes(
      @Value(value = "app.info.debug", defaultValue = "false") boolean debug,
      @Value(value = "app.info.timeout", defaultValue = "1s") Duration timeout) {
    return debug + "|" + timeout.toMillis();
  }
}
