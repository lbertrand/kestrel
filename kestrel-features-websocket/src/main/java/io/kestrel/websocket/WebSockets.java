package io.kestrel.websocket;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import io.kestrel.helidon.HelidonServerFeature;

import io.helidon.webserver.WebServerConfig;
import io.helidon.webserver.spi.ServerFeature;
import io.helidon.webserver.websocket.WsConfig;

/**
 * Configures virtual-thread-native WebSocket endpoints for Kestrel applications.
 *
 * <p>Instances are immutable and safe to share across virtual threads.
 */
public final class WebSockets implements HelidonServerFeature {

  /** Default maximum inbound message/frame payload in bytes (64 KiB). */
  public static final int DEFAULT_MAX_FRAME_BYTES = 65_536;

  /** Default per-session idle timeout (5 minutes). */
  public static final Duration DEFAULT_IDLE_TIMEOUT = Duration.ofMinutes(5);

  private final List<EndpointRegistration> endpoints;
  private final int maxFrameBytes;
  private final Duration idleTimeout;
  private final WebSocketUpgradeHandler upgradeHandler;
  private final Set<String> allowedOrigins;

  private WebSockets(
      List<EndpointRegistration> endpoints,
      int maxFrameBytes,
      Duration idleTimeout,
      WebSocketUpgradeHandler upgradeHandler,
      Set<String> allowedOrigins) {
    this.endpoints = List.copyOf(endpoints);
    this.maxFrameBytes = maxFrameBytes;
    this.idleTimeout = idleTimeout;
    this.upgradeHandler = upgradeHandler;
    this.allowedOrigins = Set.copyOf(allowedOrigins);
  }

  /** Creates a new {@link Builder} for configuring WebSocket endpoints. */
  public static Builder builder() {
    return new Builder();
  }

  /** Returns the default maximum frame/message size in bytes. */
  public int maxFrameBytes() {
    return maxFrameBytes;
  }

  /** Returns the default per-session idle timeout. */
  public Duration idleTimeout() {
    return idleTimeout;
  }

  /** Returns the ordered list of registered endpoint path templates. */
  public List<String> endpointPaths() {
    List<String> paths = new ArrayList<>(endpoints.size());
    for (EndpointRegistration reg : endpoints) {
      paths.add(reg.template().pattern());
    }
    return List.copyOf(paths);
  }

  List<EndpointRegistration> endpoints() {
    return endpoints;
  }

  WebSocketUpgradeHandler upgradeHandler() {
    return upgradeHandler;
  }

  /** Returns the configured allowed WebSocket {@code Origin} values (empty allows all origins). */
  public Set<String> allowedOrigins() {
    return allowedOrigins;
  }

  @Override
  public ServerFeature helidonFeature() {
    return new HelidonWebSocketServerFeature(this);
  }

  @Override
  public void configureServer(WebServerConfig.Builder builder) {
    int maxConfiguredFrame = maxFrameBytes;
    for (EndpointRegistration reg : endpoints) {
      if (reg.maxFrameBytes() > maxConfiguredFrame) {
        maxConfiguredFrame = reg.maxFrameBytes();
      }
    }
    WsConfig.Builder wsConfig = WsConfig.builder().maxFrameLength(maxConfiguredFrame);
    if (!allowedOrigins.isEmpty()) {
      wsConfig.origins(allowedOrigins);
    }
    builder.addProtocol(wsConfig.build());
    builder.addFeature(helidonFeature());
  }

  record EndpointRegistration(
      WebSocketPathTemplate template,
      WebSocketEndpoint endpoint,
      int maxFrameBytes,
      Duration idleTimeout) {}

  /** Fluent builder for {@link WebSockets}. */
  public static final class Builder {

    private final Map<String, EndpointRegistration> endpoints = new LinkedHashMap<>();
    private int maxFrameBytes = DEFAULT_MAX_FRAME_BYTES;
    private Duration idleTimeout = DEFAULT_IDLE_TIMEOUT;
    private WebSocketUpgradeHandler upgradeHandler = WebSocketUpgradeHandler.passThrough();
    private final Set<String> allowedOrigins = new LinkedHashSet<>();

    private Builder() {}

    /** Registers a {@link WebSocketEndpoint} at {@code path} using the builder's defaults. */
    public Builder endpoint(String path, WebSocketEndpoint endpoint) {
      return endpoint(path, endpoint, 0, Duration.ZERO);
    }

    /** Registers a {@link WebSocketEndpoint} at {@code path} with explicit limits. */
    public Builder endpoint(
        String path, WebSocketEndpoint endpoint, int maxFrameBytes, Duration idleTimeout) {
      Objects.requireNonNull(endpoint, "endpoint must not be null");
      Objects.requireNonNull(idleTimeout, "idleTimeout must not be null");
      if (maxFrameBytes < 0) {
        throw new IllegalArgumentException("maxFrameBytes must be >= 0, got: " + maxFrameBytes);
      }
      if (idleTimeout.isNegative()) {
        throw new IllegalArgumentException("idleTimeout must not be negative: " + idleTimeout);
      }
      WebSocketPathTemplate template = WebSocketPathTemplate.parse(path);
      String key = template.normalizedKey();
      if (endpoints.containsKey(key)) {
        throw new IllegalArgumentException(
            "Duplicate WebSocket endpoint path pattern: " + template.pattern());
      }
      endpoints.put(key, new EndpointRegistration(template, endpoint, maxFrameBytes, idleTimeout));
      return this;
    }

    /** Sets the default maximum inbound message/frame size in bytes. */
    public Builder maxFrameBytes(int maxFrameBytes) {
      if (maxFrameBytes <= 0) {
        throw new IllegalArgumentException("maxFrameBytes must be > 0, got: " + maxFrameBytes);
      }
      this.maxFrameBytes = maxFrameBytes;
      return this;
    }

    /** Sets the default idle timeout before an inactive WebSocket session is closed. */
    public Builder idleTimeout(Duration idleTimeout) {
      Objects.requireNonNull(idleTimeout, "idleTimeout must not be null");
      if (idleTimeout.isZero() || idleTimeout.isNegative()) {
        throw new IllegalArgumentException("idleTimeout must be positive: " + idleTimeout);
      }
      this.idleTimeout = idleTimeout;
      return this;
    }

    /** Sets an optional {@link WebSocketUpgradeHandler} invoked on HTTP upgrade handshakes. */
    public Builder upgradeHandler(WebSocketUpgradeHandler upgradeHandler) {
      this.upgradeHandler =
          Objects.requireNonNull(upgradeHandler, "upgradeHandler must not be null");
      return this;
    }

    /** Restricts WebSocket upgrade requests to the given exact {@code Origin} header values. */
    public Builder allowedOrigins(String... origins) {
      Objects.requireNonNull(origins, "origins must not be null");
      for (String origin : origins) {
        if (origin == null || origin.isBlank()) {
          throw new IllegalArgumentException("allowedOrigin must not be null or blank");
        }
        this.allowedOrigins.add(origin.trim());
      }
      return this;
    }

    /** Restricts WebSocket upgrade requests to the given exact {@code Origin} header values. */
    public Builder allowedOrigins(Collection<String> origins) {
      Objects.requireNonNull(origins, "origins must not be null");
      for (String origin : origins) {
        if (origin == null || origin.isBlank()) {
          throw new IllegalArgumentException("allowedOrigin must not be null or blank");
        }
        this.allowedOrigins.add(origin.trim());
      }
      return this;
    }

    /** Builds an immutable {@link WebSockets} server feature. */
    public WebSockets build() {
      if (endpoints.isEmpty()) {
        throw new IllegalStateException("At least one WebSocket endpoint must be registered");
      }
      List<EndpointRegistration> resolved = new ArrayList<>(endpoints.size());
      for (EndpointRegistration reg : endpoints.values()) {
        int effectiveFrame = reg.maxFrameBytes() > 0 ? reg.maxFrameBytes() : maxFrameBytes;
        Duration effectiveIdle = !reg.idleTimeout().isZero() ? reg.idleTimeout() : idleTimeout;
        resolved.add(
            new EndpointRegistration(
                reg.template(), reg.endpoint(), effectiveFrame, effectiveIdle));
      }
      return new WebSockets(resolved, maxFrameBytes, idleTimeout, upgradeHandler, allowedOrigins);
    }
  }
}
