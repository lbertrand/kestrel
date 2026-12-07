package io.kestrel.aot.api;

import java.util.Map;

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
    String innerResVar) {}
