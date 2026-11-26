package io.kestrel.aot.mapping;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Customizes how a target record component is populated by an AOT {@link Mapper} method. */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.SOURCE)
@Repeatable(Mappings.class)
public @interface Mapping {

  /** Target record component name. */
  String target();

  /**
   * Source parameter name or dotted component path (for example {@code "title"} or {@code
   * "row.title"}).
   */
  String source() default "";

  /** Literal constant value parsed at compile time into the target component type. */
  String constant() default "";

  /** Raw Java fallback expression used when omitted or when source evaluates to {@code null}. */
  String defaultExpression() default "";

  /**
   * When {@code true}, leaves an {@code Optional} or nullable reference component empty/{@code
   * null}.
   */
  boolean ignore() default false;
}
