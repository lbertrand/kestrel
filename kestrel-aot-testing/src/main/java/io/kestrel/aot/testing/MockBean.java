package io.kestrel.aot.testing;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a bean override in a {@link KestrelAotTest} class.
 *
 * <p>If the field is already initialized (e.g., to a fake or stub), that instance is wired into the
 * AOT application. If the field is {@code null} and Mockito is available on the test classpath, a
 * Mockito mock is created automatically and assigned to the field.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface MockBean {}
