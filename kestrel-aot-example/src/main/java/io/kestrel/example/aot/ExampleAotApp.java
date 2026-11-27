package io.kestrel.example.aot;

import static io.kestrel.Kestrel.run;

import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.config.ConfigSource;
import io.kestrel.aot.cors.Cors;
import io.kestrel.aot.observability.Observe;
import io.kestrel.aot.openapi.OpenApi;
import io.kestrel.aot.openapi.OpenApiUiMode;
import io.kestrel.aot.staticfiles.StaticFiles;

/** AOT example application entry point. */
@Kestrel
@ConfigSource(classpath = "application.properties", optional = true)
@Observe
@OpenApi(title = "Kestrel AOT Example API", version = "1.0.0", ui = OpenApiUiMode.SCALAR)
@Cors(
    allowedOrigins = "https://app.example.com",
    allowedMethods = {"GET", "POST", "PUT", "DELETE", "PATCH"},
    allowedHeaders = {"Content-Type", "Authorization"},
    exposedHeaders = {"X-Job-ID"},
    allowCredentials = true,
    maxAgeSeconds = 3600)
@StaticFiles(location = "static", context = "/")
@StaticFiles(location = "static", context = "/assets")
public class ExampleAotApp {

  /**
   * Starts the AOT-compiled Kestrel example application.
   *
   * @param args Command-line arguments.
   */
  public static void main(String[] args) {
    run(args);
  }
}
