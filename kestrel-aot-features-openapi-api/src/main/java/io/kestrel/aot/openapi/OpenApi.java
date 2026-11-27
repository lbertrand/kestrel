package io.kestrel.aot.openapi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Enables build-time OpenAPI 3.1 specification generation and runtime endpoint serving on a
 * {@code @Kestrel} application class.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface OpenApi {
  /** API title exposed in {@code info.title}. */
  String title();

  /** API version exposed in {@code info.version}. */
  String version() default "1.0.0";

  /** Optional API description exposed in {@code info.description}. */
  String description() default "";

  /** Optional server base URLs exposed in {@code servers}. */
  String[] servers() default {};

  /** Route path serving the generated OpenAPI JSON document. */
  String jsonPath() default "/openapi.json";

  /** Route path serving the generated OpenAPI YAML document. */
  String yamlPath() default "/openapi.yaml";

  /** Optional lightweight interactive documentation UI mode. */
  OpenApiUiMode ui() default OpenApiUiMode.NONE;

  /** Route path serving the interactive HTML UI when {@link #ui()} is enabled. */
  String uiPath() default "/openapi";
}
