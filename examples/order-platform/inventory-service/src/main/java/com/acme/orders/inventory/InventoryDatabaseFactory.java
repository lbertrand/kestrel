package com.acme.orders.inventory;

import io.kestrel.Config;
import io.kestrel.aot.annotations.Bean;
import io.kestrel.aot.annotations.Factory;
import io.kestrel.aot.jdbc.Migrations;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;

@Factory
@Migrations
public class InventoryDatabaseFactory {

  @Bean
  public Database database(Config config) {
    String url =
        config.getString("app.db.url").orElse("jdbc:h2:mem:inventory_db;DB_CLOSE_DELAY=-1");
    String username = config.getString("app.db.username").orElse("sa");
    String password = config.getString("app.db.password").orElse("");
    return Database.create(
        DatabaseConfig.builder(url)
            .username(username)
            .password(password)
            .poolName("inventory-pool")
            .maximumPoolSize(8)
            .build());
  }
}
