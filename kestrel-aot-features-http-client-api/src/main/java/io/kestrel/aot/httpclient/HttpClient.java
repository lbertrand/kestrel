package io.kestrel.aot.httpclient;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an interface as a declarative outbound HTTP client compiled at build time into a
 * zero-reflection {@code KestrelHttpClient} implementation and registered as a {@code @Singleton}
 * bean.
 *
 * <p>Specify either {@link #baseUrl()} or {@link #configPrefix()}.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface HttpClient {

  /**
   * Static base URL for all requests (for example {@code "https://api.example.com"}).
   *
   * @return Base URL, or empty when configured via {@link #configPrefix()}.
   */
  String baseUrl() default "";

  /**
   * Configuration prefix bound via {@code KestrelHttpClient.fromConfig(config, prefix)} (for
   * example {@code "services.inventory"}).
   *
   * @return Configuration prefix, or empty when configured via {@link #baseUrl()}.
   */
  String configPrefix() default "";
}
