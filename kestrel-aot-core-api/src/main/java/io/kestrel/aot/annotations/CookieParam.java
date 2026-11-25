package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a controller method parameter to be populated from an HTTP request cookie.
 *
 * @see io.kestrel.KestrelRequest#cookie(String)
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.PARAMETER)
public @interface CookieParam {

  /**
   * The HTTP cookie name.
   *
   * @return The cookie name.
   */
  String value();
}
