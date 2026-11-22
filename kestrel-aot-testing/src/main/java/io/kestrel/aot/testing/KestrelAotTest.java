package io.kestrel.aot.testing;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import io.kestrel.testing.KestrelTest;

/**
 * Convenience meta-annotation for JUnit integration tests that boots an AOT-compiled Kestrel
 * application via {@link AotAppProvider}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@KestrelTest(provider = AotAppProvider.class)
public @interface KestrelAotTest {}
