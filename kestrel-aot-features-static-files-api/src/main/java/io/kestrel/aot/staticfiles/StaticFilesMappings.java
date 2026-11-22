package io.kestrel.aot.staticfiles;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Container annotation for repeatable {@link StaticFiles} declarations. */
@Retention(RetentionPolicy.SOURCE)
@Target(ElementType.TYPE)
public @interface StaticFilesMappings {

  /**
   * The declared static file mappings.
   *
   * @return The {@link StaticFiles} annotations.
   */
  StaticFiles[] value();
}
