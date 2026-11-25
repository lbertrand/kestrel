package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a controller method parameter to be populated from an HTTP request header.
 *
 * @see io.kestrel.KestrelRequest#header(String)
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.PARAMETER)
public @interface HeaderParam {

  /**
   * The case-insensitive HTTP header name.
   *
   * @return The header name.
   */
  String value();
}
