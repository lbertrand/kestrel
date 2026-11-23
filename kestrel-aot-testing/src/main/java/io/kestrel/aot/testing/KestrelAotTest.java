package io.kestrel.aot.testing;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.extension.ExtendWith;

/**
 * JUnit 5 annotation for integration and slice testing of AOT-compiled Kestrel applications via
 * {@link AotAppProvider}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@ExtendWith(KestrelAotTestExtension.class)
public @interface KestrelAotTest {

  /**
   * Optional list of {@code @Path} controller classes to load in this test. When empty, all
   * controllers in the application are loaded.
   */
  Class<?>[] controllers() default {};
}
