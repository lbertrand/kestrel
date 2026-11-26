package io.kestrel.aot.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;

/**
 * Compile-time SPI for extensions that emit route-level guard statements and custom parameter
 * bindings into generated {@code *_RouteProvider} handlers.
 */
public interface RouteGuardGenerator {

  /**
   * Initializes this generator with the active annotation-processing environment.
   *
   * @param processingEnv The compiler processing environment.
   */
  default void init(ProcessingEnvironment processingEnv) {}

  /**
   * Returns any collaborator bean types (for example policy beans) required by {@code controller}
   * guards so they are wired into {@code *_RouteProvider} via {@code BeanGraphPlanner}.
   *
   * @param controller The controller type being compiled.
   * @param methods The route methods declared on {@code controller}.
   * @return Required collaborator bean types.
   */
  default Set<TypeElement> requiredBeans(TypeElement controller, List<ExecutableElement> methods) {
    return Set.of();
  }

  /**
   * Generates optional guard statements emitted at the start of the route lambda before parameter
   * binding.
   *
   * @param controller The controller type.
   * @param method The route method.
   * @param providerBuilder The {@code *_RouteProvider} class builder.
   * @param collaboratorFields Map from collaborator qualified type name to field expression (e.g.,
   *     {@code this.guardBean0}).
   * @return Guard statements to emit at the start of the route handler, if applicable.
   */
  default Optional<CodeBlock> generateRouteGuard(
      TypeElement controller,
      ExecutableElement method,
      TypeSpec.Builder providerBuilder,
      Map<String, String> collaboratorFields) {
    return Optional.empty();
  }

  /**
   * Generates optional parameter binding statements for a route method parameter not handled by
   * core Kestrel parameter annotations.
   *
   * @param param The route method parameter element.
   * @param argName The local variable name expected when calling the controller method.
   * @param providerBuilder The {@code *_RouteProvider} class builder.
   * @return Binding statements initializing {@code argName}, if applicable.
   */
  default Optional<CodeBlock> generateParameterBinding(
      VariableElement param, String argName, TypeSpec.Builder providerBuilder) {
    return Optional.empty();
  }
}
