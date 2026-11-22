package io.kestrel.example.aot;

import static io.kestrel.Kestrel.run;

import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.config.ConfigSource;
import io.kestrel.aot.staticfiles.StaticFiles;

/** AOT example application entry point. */
@Kestrel
@ConfigSource(classpath = "application.properties", optional = true)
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
