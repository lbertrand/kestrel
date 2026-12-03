package io.kestrel.aot.cache;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a compile-time wired {@code io.kestrel.cache.Cache<K, V>} bean registered with
 * {@code @Named} qualification and {@code LifecycleComponent} shutdown management.
 */
@Repeatable(CacheSpecs.class)
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface CacheSpec {

  /**
   * Unique non-blank cache and {@code @Named} bean name.
   *
   * @return Cache name.
   */
  String name();

  /**
   * Maximum entry capacity ({@code >= 1}).
   *
   * @return Maximum cache size.
   */
  int maxSize() default 1000;

  /**
   * Positive ISO-8601 duration string for entry time-to-live (e.g. {@code "PT5M"}).
   *
   * @return TTL duration string.
   */
  String ttl() default "PT5M";

  /**
   * Optional key type parameter for typed {@code Cache<K, V>} injection.
   *
   * @return Key class.
   */
  Class<?> keyType() default Object.class;

  /**
   * Optional value type parameter for typed {@code Cache<K, V>} injection.
   *
   * @return Value class.
   */
  Class<?> valueType() default Object.class;
}
