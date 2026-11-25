package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Meta-annotation used to identify persistence model markers (such as {@code @RowMapped} or
 * {@code @Table}).
 *
 * <p>{@code kestrel-aot-core} uses this marker alongside {@link MediaMarker} to enforce strict
 * compile-time separation between database persistence records and HTTP media DTOs without coupling
 * feature modules together.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.ANNOTATION_TYPE)
public @interface PersistenceMarker {}
