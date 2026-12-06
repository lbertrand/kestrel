package io.kestrel.aot;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.TypeElement;

import io.kestrel.aot.api.BeanWiringContext;

import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * Service Provider Interface (SPI) for Kestrel AOT extensions. *
 *
 * <p>Modular components implement this to participate in the Ahead-Of-Time compilation process,
 * allowing for metadata analysis and source code generation.
 */
public interface KestrelAotExtension {

  /**
   * Initializes the extension with the processing environment.
   *
   * @param processingEnv The compiler's processing environment.
   */
  void init(ProcessingEnvironment processingEnv);

  /**
   * Returns the set of fully qualified annotation names this extension handles.
   *
   * @return A set of supported annotation strings.
   */
  Set<String> getSupportedAnnotationTypes();

  /**
   * Analyzes the current round of compilation to collect metadata.
   *
   * @param roundEnv The environment for the current round.
   */
  void analyze(RoundEnvironment roundEnv);

  /**
   * Generates source code based on the metadata collected during analysis.
   *
   * @throws IOException If an I/O error occurs during file writing.
   */
  void generate() throws IOException;

  /**
   * Generates initial source code that might need further processing by other annotation
   * processors. This is called at the end of each processing round, except the final one.
   *
   * @throws IOException If an I/O error occurs during file writing.
   */
  default void generateInitial() throws IOException {}

  /**
   * Returns direct programmatic builder statements contributed to the generated {@code createApp()}
   * method of the {@code @Kestrel} application bootstrap (e.g., {@code builder.routes(...)} or
   * {@code builder.feature(...)}).
   *
   * @param builderVar The variable name of the {@code KestrelBuilder} inside {@code createApp()}.
   * @return Ordered list of JavaPoet {@link CodeBlock} statements to emit inside {@code
   *     createApp()}.
   */
  default List<CodeBlock> contributeToApplication(String builderVar) {
    return List.of();
  }

  /**
   * Returns direct programmatic builder statements contributed to the generated {@code createApp()}
   * method, using {@code wiring} to resolve AOT-wired dependencies and test filtering.
   *
   * @param builderVar The variable name of the {@code KestrelBuilder} inside {@code createApp()}.
   * @param wiring Compile-time bean wiring context.
   * @return Ordered list of JavaPoet {@link CodeBlock} statements.
   */
  default List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    return contributeToApplication(builderVar);
  }

  /**
   * Returns bean/component types owned by this extension that should participate in compile-time
   * constructor wiring.
   *
   * @return Set of {@link TypeElement}s requiring compile-time instantiation.
   */
  default Set<TypeElement> requiredBeans() {
    return Set.of();
  }

  /**
   * Returns an optional expression producing the startup {@code io.kestrel.Config} instance (for
   * example {@code DynamicConfig.builder()...build()}), or {@code null} if not overridden.
   */
  default @Nullable CodeBlock configExpression() {
    return null;
  }

  /**
   * Returns compiler processor options recognized by this extension (for {@code -Akey=value}).
   *
   * @return Set of supported option keys.
   */
  default Set<String> getSupportedOptions() {
    return Set.of();
  }

  /**
   * Returns deterministic ordering priority for extension registration and application
   * contributions (lower values run earlier; default {@code 0}).
   */
  default int order() {
    return 0;
  }

  /**
   * Returns {@code true} if this extension emitted a compile-time error during analysis or
   * generation, signaling {@code KestrelAotProcessor} to skip final application generation.
   */
  default boolean hasErrors() {
    return false;
  }
}
