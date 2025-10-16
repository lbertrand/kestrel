package io.kestrel.aot;

import java.io.IOException;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;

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
}
