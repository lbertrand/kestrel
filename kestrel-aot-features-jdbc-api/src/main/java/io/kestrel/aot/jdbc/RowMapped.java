package io.kestrel.aot.jdbc;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import io.kestrel.aot.annotations.PersistenceMarker;

/**
 * Marks a public {@code record} for compile-time generation of a zero-reflection {@code
 * <Record>_RowMapper} implementing {@code io.kestrel.jdbc.RowMapper}.
 */
@PersistenceMarker
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.SOURCE)
public @interface RowMapped {}
