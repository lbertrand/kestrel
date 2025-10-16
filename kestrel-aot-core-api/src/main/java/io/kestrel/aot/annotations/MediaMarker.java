package io.kestrel.aot.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Meta-annotation used to identify media type markers (like @Json or @Text).
 *
 * <p>AOT generators use this to identify if a specific format is being explicitly requested,
 * allowing them to yield to each other without hardcoding dependency names.
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.ANNOTATION_TYPE)
public @interface MediaMarker {}
