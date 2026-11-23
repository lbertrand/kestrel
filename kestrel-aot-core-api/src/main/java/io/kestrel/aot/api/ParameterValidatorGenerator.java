package io.kestrel.aot.api;

import java.util.Optional;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.VariableElement;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;

/**
 * Compile-time SPI for extensions that emit parameter validation code into generated {@code
 * *_RouteProvider} handlers.
 */
public interface ParameterValidatorGenerator {

  /**
   * Initializes this generator with the active annotation-processing environment.
   *
   * @param processingEnv The compiler processing environment.
   */
  default void init(ProcessingEnvironment processingEnv) {}

  /**
   * Generates optional validation statements for a bound route parameter.
   *
   * @param param The route method parameter element.
   * @param argName The local variable name holding the extracted parameter value.
   * @param providerBuilder The {@code *_RouteProvider} class builder (for any static helper
   *     fields).
   * @return Validation statements to emit immediately after parameter extraction, if applicable.
   */
  Optional<CodeBlock> generateParameterValidation(
      VariableElement param, String argName, TypeSpec.Builder providerBuilder);
}
