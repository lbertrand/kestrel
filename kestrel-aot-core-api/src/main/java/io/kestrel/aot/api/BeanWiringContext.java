package io.kestrel.aot.api;

import java.util.Optional;
import javax.lang.model.element.TypeElement;

import com.palantir.javapoet.CodeBlock;

/**
 * Compile-time wiring context passed to {@code KestrelAotExtension} contributions so extensions can
 * reference AOT-wired bean expressions, startup configuration, and test filtering.
 */
public interface BeanWiringContext {

  /**
   * Returns a JavaPoet expression evaluating to the wired instance for {@code type}.
   *
   * @param type The required component/bean type.
   * @return Expression referencing the wired bean or constructing it directly.
   */
  CodeBlock resolve(TypeElement type);

  /**
   * Returns a JavaPoet expression evaluating to the wired instance for {@code type} if one is
   * registered in the bean graph.
   *
   * @param type The optional component/bean type.
   * @return Wired bean expression, or empty if no matching bean is registered.
   */
  default Optional<CodeBlock> resolveOptional(TypeElement type) {
    return Optional.empty();
  }

  /**
   * Returns a JavaPoet expression evaluating to the wired instance for {@code qualifiedTypeName} if
   * one is registered in the bean graph.
   *
   * @param qualifiedTypeName Fully qualified bean type name.
   * @return Wired bean expression, or empty if no matching bean is registered.
   */
  default Optional<CodeBlock> resolveOptional(String qualifiedTypeName) {
    return Optional.empty();
  }

  /**
   * Returns the local variable name holding startup {@code io.kestrel.Config}, or {@code null} if
   * not bound.
   */
  @org.jspecify.annotations.Nullable String configVar();

  /** Returns {@code true} when generating the test-only override/filter bootstrap method. */
  boolean isTestMode();

  /**
   * Returns the {@code Set<Class<?>>} parameter name used to filter controllers in test mode, or
   * {@code null} in production mode.
   */
  @org.jspecify.annotations.Nullable String controllersFilterVar();
}
