package io.kestrel.aot.api;

import java.util.Map;
import java.util.Objects;

import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;

/**
 * Context passed to {@link RouteGuardGenerator#generateRouteWrapper} for chained wrapping and
 * constructor-hoisted helper fields.
 */
public record RouteWrapperContext(
    TypeSpec.Builder providerBuilder,
    MethodSpec.Builder constructorBuilder,
    Map<String, String> collaboratorFields,
    String outerReqVar,
    String outerResVar,
    String innerReqVar,
    String innerResVar) {

  /** Validates non-null components and defensively copies {@code collaboratorFields}. */
  public RouteWrapperContext {
    Objects.requireNonNull(providerBuilder, "providerBuilder must not be null");
    Objects.requireNonNull(constructorBuilder, "constructorBuilder must not be null");
    collaboratorFields =
        Map.copyOf(
            Objects.requireNonNull(collaboratorFields, "collaboratorFields must not be null"));
    Objects.requireNonNull(outerReqVar, "outerReqVar must not be null");
    Objects.requireNonNull(outerResVar, "outerResVar must not be null");
    Objects.requireNonNull(innerReqVar, "innerReqVar must not be null");
    Objects.requireNonNull(innerResVar, "innerResVar must not be null");
  }
}
