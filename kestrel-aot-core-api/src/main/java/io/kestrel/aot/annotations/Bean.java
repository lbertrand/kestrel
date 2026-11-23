package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Marks a method on a {@link Factory} class that produces a compile-time singleton bean. */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface Bean {}
