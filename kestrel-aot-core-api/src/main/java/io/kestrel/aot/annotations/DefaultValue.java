package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Supplies a compile-time-validated default value for a {@link ConfigPrefix} record component when
 * no matching key is configured at runtime.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.RECORD_COMPONENT)
public @interface DefaultValue {

  /**
   * Default string representation parsed according to the component's type.
   *
   * @return The default value literal.
   */
  String value();
}
