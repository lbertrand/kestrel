package io.kestrel.json;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import io.kestrel.aot.annotations.MediaMarker;

/**
 * Marks a route method, controller class, or parameter for JSON media processing.
 *
 * <p>This annotation acts as a {@link MediaMarker} for the Kestrel AOT router. When placed on a
 * controller class or route method, it selects the JSON generator for all routes in that scope.
 * When placed on a {@code @Body} parameter, it specifically requests JSON deserialization for that
 * parameter.
 *
 * <p>Note: This is strictly for router media selection. Serialization of DTOs/Records is handled by
 * the underlying JSON provider (e.g., Avaje JsonB).
 */
@Retention(RetentionPolicy.SOURCE)
@Target({ElementType.TYPE, ElementType.METHOD, ElementType.PARAMETER})
@MediaMarker
public @interface Json {}
