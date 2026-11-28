package io.kestrel.aot.testing;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a bean override in a {@link KestrelAotTest} class.
 *
 * <p>The field must be initialized with a fake or stub instance, which is wired directly into the
 * AOT application without runtime mocking or reflection.
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface MockBean {}
