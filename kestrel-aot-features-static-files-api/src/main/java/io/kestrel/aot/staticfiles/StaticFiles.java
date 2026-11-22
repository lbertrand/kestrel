package io.kestrel.aot.staticfiles;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a static classpath resource mapping to register on a {@code @Kestrel} AOT application.
 */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
@Repeatable(StaticFilesMappings.class)
public @interface StaticFiles {

  /**
   * Classpath directory from which static assets are served (e.g., {@code "static"}).
   *
   * @return The classpath resource location.
   */
  String location();

  /**
   * Web context prefix under which the static assets are exposed. Defaults to {@code "/"}.
   *
   * @return The web context path starting with {@code '/'}.
   */
  String context() default "/";
}
