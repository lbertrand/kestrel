package io.kestrel.example.aot;

import java.time.Duration;
import java.util.List;

import io.kestrel.aot.annotations.ConfigPrefix;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Value;
import io.kestrel.json.Json;

/** Demonstrates startup-bound {@link ConfigPrefix} constructor injection and {@link Value}. */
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

  /**
   * Constructs {@link ConfigRoutes} with startup-bound configuration.
   *
   * @param appInfo Bound configuration for {@code app.info.*}.
   */
  public ConfigRoutes(AppInfoConfig appInfo) {
    this.appInfo = appInfo;
  }

  @Get("/info")
  @Json
  public AppInfoView info() {
    return new AppInfoView(
        appInfo.name(),
        appInfo.maxConnections(),
        appInfo.debug(),
        appInfo.timeout().toMillis(),
        appInfo.tags(),
        appInfo.region().orElse("default"));
  }

  @Get("/value")
  public String valueTypes(
      @Value(value = "app.info.debug", defaultValue = "false") boolean debug,
      @Value(value = "app.info.timeout", defaultValue = "1s") Duration timeout) {
    return debug + "|" + timeout.toMillis();
  }
}
