package io.kestrel.testing;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.extension.ExtendWith;

/** A JUnit 5 extension that starts a Kestrel application for integration testing. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@ExtendWith(KestrelTestExtension.class)
public @interface KestrelTest {
  /**
   * Specifies the application provider for the test.
   *
   * @return The application provider class to be used for the test.
   */
  Class<? extends KestrelAppProvider> provider() default None.class;

  /** A placeholder class to signify that no provider has been set. */
  final class None implements KestrelAppProvider {
    @Override
    public io.kestrel.Kestrel createApp() {
      throw new UnsupportedOperationException("No provider specified for @KestrelTest");
    }
  }
}
