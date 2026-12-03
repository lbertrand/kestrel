package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Binds a named part from a {@code @Multipart} request to {@code MultipartPart}, {@code
 * Optional<MultipartPart>}, {@code List<MultipartPart>}, {@code String}, or {@code
 * Optional<String>}.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.PARAMETER)
public @interface Part {

  /**
   * Form field / part name from {@code Content-Disposition}.
   *
   * @return Non-blank part name.
   */
  String value();
}
