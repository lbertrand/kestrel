package com.acme.orders.order;

import java.util.Map;
import java.util.Set;

import io.kestrel.Config;
import io.kestrel.aot.annotations.Bean;
import io.kestrel.aot.annotations.Factory;
import io.kestrel.aot.jdbc.Migrations;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;
import io.kestrel.locks.InMemoryLockManager;
import io.kestrel.locks.LockManager;
import io.kestrel.messaging.InMemoryMessageBus;
import io.kestrel.messaging.KafkaMessagePublisher;
import io.kestrel.messaging.MessagePublisher;
import io.kestrel.messaging.MessagingConfig;
import io.kestrel.security.Authenticator;
import io.kestrel.security.JwtAuthenticator;
import io.kestrel.security.RolePermissionResolver;

@Factory
@Migrations
public class OrderInfraFactory {

  public static final String DEFAULT_JWT_SECRET = "order-platform-dev-jwt-secret-32b!";

  @Bean
  public Database database(Config config) {
    String url = config.getString("app.db.url").orElse("jdbc:h2:mem:order_db;DB_CLOSE_DELAY=-1");
    String username = config.getString("app.db.username").orElse("sa");
    String password = config.getString("app.db.password").orElse("");
    return Database.create(
        DatabaseConfig.builder(url)
            .username(username)
            .password(password)
            .poolName("order-pool")
            .maximumPoolSize(8)
            .build());
  }

  @Bean
  public Authenticator authenticator(Config config) {
    String secret = config.getString("app.jwt.secret").orElse(DEFAULT_JWT_SECRET);
    return JwtAuthenticator.builder()
        .hmacSecret(secret)
        .rolePermissionResolver(
            RolePermissionResolver.of(
                Map.of(
                    "CUSTOMER", Set.of("orders:write", "orders:read"),
                    "ADMIN", Set.of("orders:*"))))
        .build();
  }

  @Bean
  public MessagePublisher messagePublisher(Config config) {
    return config
        .getString("messaging.bootstrap-servers")
        .filter(s -> !s.isBlank())
        .map(
            servers ->
                (MessagePublisher)
                    KafkaMessagePublisher.create(MessagingConfig.builder(servers).build()))
        .orElseGet(InMemoryMessageBus::create);
  }

  @Bean
  public LockManager lockManager() {
    return InMemoryLockManager.create();
  }
}
