package io.kestrel.example.aot;

import io.kestrel.Config;
import io.kestrel.aot.annotations.Bean;
import io.kestrel.aot.annotations.Factory;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseConfig;

/** Compile-time wired factory producing a lifecycle-managed H2 {@link Database} bean. */
@Factory
public class DatabaseFactory {

  /**
   * Creates and initializes the H2 {@link Database} pool.
   *
   * @param config Application startup configuration.
   * @return Initialized {@link Database}.
   */
  @Bean
  public Database database(Config config) {
    String url =
        config.getString("app.db.url").orElse("jdbc:h2:mem:kestrel_aot_example;DB_CLOSE_DELAY=-1");
    Database db =
        Database.create(DatabaseConfig.builder(url).poolName("aot-h2").maximumPoolSize(8).build());
    db.execute(
        "CREATE TABLE IF NOT EXISTS notes (id IDENTITY PRIMARY KEY, title VARCHAR(255) NOT NULL,"
            + " note_body VARCHAR(1000) NOT NULL)");
    return db;
  }
}
