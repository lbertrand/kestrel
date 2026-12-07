package io.kestrel.messaging;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import io.kestrel.Config;

/**
 * Immutable configuration for Kestrel messaging producers and consumers.
 *
 * <p>Instances are immutable and safe to share across virtual threads.
 */
public final class MessagingConfig {

  /** Default Kafka poll timeout. */
  public static final Duration DEFAULT_POLL_TIMEOUT = Duration.ofMillis(200);

  /** Default synchronous send timeout. */
  public static final Duration DEFAULT_SEND_TIMEOUT = Duration.ofSeconds(10);

  private final String bootstrapServers;
  private final String defaultGroupId;
  private final String clientId;
  private final Duration pollTimeout;
  private final Duration sendTimeout;
  private final Map<String, String> properties;

  private MessagingConfig(
      String bootstrapServers,
      String defaultGroupId,
      String clientId,
      Duration pollTimeout,
      Duration sendTimeout,
      Map<String, String> properties) {
    this.bootstrapServers = bootstrapServers;
    this.defaultGroupId = defaultGroupId;
    this.clientId = clientId;
    this.pollTimeout = pollTimeout;
    this.sendTimeout = sendTimeout;
    this.properties = Map.copyOf(properties);
  }

  /** Creates a {@link Builder} targeting {@code bootstrapServers}. */
  public static Builder builder(String bootstrapServers) {
    return new Builder(bootstrapServers);
  }

  /**
   * Loads {@link MessagingConfig} from {@link Config} keys under {@code kestrel.messaging.*}.
   *
   * @param config Kestrel configuration instance.
   * @return Resolved {@link MessagingConfig}.
   */
  public static MessagingConfig fromConfig(Config config) {
    Objects.requireNonNull(config, "config must not be null");
    String servers =
        config.getString("kestrel.messaging.bootstrap-servers").orElse("localhost:9092");
    Builder builder = builder(servers);
    config.getString("kestrel.messaging.group-id").ifPresent(builder::defaultGroupId);
    config.getString("kestrel.messaging.client-id").ifPresent(builder::clientId);
    config
        .getString("kestrel.messaging.poll-timeout")
        .map(Duration::parse)
        .ifPresent(builder::pollTimeout);
    config
        .getString("kestrel.messaging.send-timeout")
        .map(Duration::parse)
        .ifPresent(builder::sendTimeout);
    return builder.build();
  }

  /** Returns the comma-separated broker bootstrap servers. */
  public String bootstrapServers() {
    return bootstrapServers;
  }

  /** Returns the default consumer group identifier. */
  public String defaultGroupId() {
    return defaultGroupId;
  }

  /** Returns the client identifier sent to brokers. */
  public String clientId() {
    return clientId;
  }

  /** Returns the consumer poll timeout. */
  public Duration pollTimeout() {
    return pollTimeout;
  }

  /** Returns the synchronous send timeout. */
  public Duration sendTimeout() {
    return sendTimeout;
  }

  /** Returns additional immutable broker properties. */
  public Map<String, String> properties() {
    return properties;
  }

  Map<String, Object> toProducerProperties() {
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("bootstrap.servers", bootstrapServers);
    props.put("client.id", clientId);
    props.put("acks", "all");
    props.putAll(properties);
    return props;
  }

  Map<String, Object> toConsumerProperties(String groupId) {
    return toConsumerProperties(groupId, null);
  }

  Map<String, Object> toConsumerProperties(
      String groupId, @org.jspecify.annotations.Nullable String clientIdSuffix) {
    Map<String, Object> props = new LinkedHashMap<>();
    props.put("bootstrap.servers", bootstrapServers);
    props.put("group.id", groupId);
    props.put(
        "client.id",
        clientIdSuffix != null && !clientIdSuffix.isBlank()
            ? clientId + "-" + clientIdSuffix
            : clientId);
    props.put("auto.offset.reset", "earliest");
    props.putAll(properties);
    props.put("enable.auto.commit", "false");
    return props;
  }

  /** Fluent builder for {@link MessagingConfig}. */
  public static final class Builder {

    private final String bootstrapServers;
    private String defaultGroupId = "kestrel-app";
    private String clientId = "kestrel-messaging";
    private Duration pollTimeout = DEFAULT_POLL_TIMEOUT;
    private Duration sendTimeout = DEFAULT_SEND_TIMEOUT;
    private final Map<String, String> properties = new LinkedHashMap<>();

    private Builder(String bootstrapServers) {
      if (bootstrapServers == null || bootstrapServers.isBlank()) {
        throw new IllegalArgumentException("bootstrapServers must not be null or blank");
      }
      this.bootstrapServers = bootstrapServers.trim();
    }

    /** Sets the default consumer group ID used when {@code @MessageListener} omits one. */
    public Builder defaultGroupId(String defaultGroupId) {
      if (defaultGroupId == null || defaultGroupId.isBlank()) {
        throw new IllegalArgumentException("defaultGroupId must not be null or blank");
      }
      this.defaultGroupId = defaultGroupId.trim();
      return this;
    }

    /** Sets the broker client ID. */
    public Builder clientId(String clientId) {
      if (clientId == null || clientId.isBlank()) {
        throw new IllegalArgumentException("clientId must not be null or blank");
      }
      this.clientId = clientId.trim();
      return this;
    }

    /** Sets the consumer poll timeout (must be {@code >= 1ms}). */
    public Builder pollTimeout(Duration pollTimeout) {
      Objects.requireNonNull(pollTimeout, "pollTimeout must not be null");
      if (pollTimeout.isZero() || pollTimeout.isNegative() || pollTimeout.toMillis() < 1L) {
        throw new IllegalArgumentException("pollTimeout must be >= 1ms: " + pollTimeout);
      }
      this.pollTimeout = pollTimeout;
      return this;
    }

    /** Sets the synchronous producer send timeout (must be {@code >= 1ms}). */
    public Builder sendTimeout(Duration sendTimeout) {
      Objects.requireNonNull(sendTimeout, "sendTimeout must not be null");
      if (sendTimeout.isZero() || sendTimeout.isNegative() || sendTimeout.toMillis() < 1L) {
        throw new IllegalArgumentException("sendTimeout must be >= 1ms: " + sendTimeout);
      }
      this.sendTimeout = sendTimeout;
      return this;
    }

    /** Adds an extra broker configuration property. */
    public Builder property(String key, String value) {
      if (key == null || key.isBlank()) {
        throw new IllegalArgumentException("property key must not be null or blank");
      }
      Objects.requireNonNull(value, "property value must not be null");
      this.properties.put(key.trim(), value);
      return this;
    }

    /** Builds an immutable {@link MessagingConfig}. */
    public MessagingConfig build() {
      return new MessagingConfig(
          bootstrapServers, defaultGroupId, clientId, pollTimeout, sendTimeout, properties);
    }
  }
}
