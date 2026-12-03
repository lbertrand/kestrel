package io.kestrel.aot;

import java.util.List;
import java.util.Map;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;

import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.CookieParam;
import io.kestrel.aot.annotations.HeaderParam;
import io.kestrel.aot.annotations.Pagination;
import io.kestrel.aot.annotations.Part;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.QueryParam;
import io.kestrel.aot.annotations.Value;
import io.kestrel.aot.api.MediaGenerator;
import io.kestrel.aot.api.ParameterValidatorGenerator;
import io.kestrel.aot.api.RouteGuardGenerator;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;

/** Emits zero-reflection parameter binding and validation code for AOT route handlers. */
final class RouteParameterCodegen {

  private final ProcessingEnvironment processingEnv;
  private final List<ParameterValidatorGenerator> paramValidators;
  private final List<RouteGuardGenerator> routeGuards;

  RouteParameterCodegen(
      ProcessingEnvironment processingEnv,
      List<ParameterValidatorGenerator> paramValidators,
      List<RouteGuardGenerator> routeGuards) {
    this.processingEnv = processingEnv;
    this.paramValidators = paramValidators;
    this.routeGuards = routeGuards;
  }

  boolean processParameters(
      CodeBlock.Builder body,
      List<String> args,
      ExecutableElement method,
      MediaContext context,
      Map<VariableElement, String> startupRouteVars,
      TypeSpec.Builder typeBuilder) {
    boolean needsConfig = false;
    for (VariableElement param : method.getParameters()) {
      String argName = param.getSimpleName().toString();
      TypeName type = TypeName.get(param.asType());
      if (startupRouteVars.containsKey(param)) {
        argName = startupRouteVars.get(param);
      } else if (param.getAnnotation(Value.class) != null) {
        needsConfig = true;
        ConfigCodegen.emitValueInjection(
            body, argName, "config", param, param.getAnnotation(Value.class), processingEnv);
      } else if (type.toString().contains("KestrelResponse")) {
        argName = "res";
      } else if (type.toString().contains("KestrelRequest")) {
        argName = "req";
      } else if (HttpPrimitivesCodegen.SSE_EMITTER_FQN.equals(type.toString())) {
        argName = "kestrelSse";
      } else if (HttpPrimitivesCodegen.MULTIPART_FORM_FQN.equals(type.toString())) {
        argName = "kestrelMultipart";
      } else {
        bindRequestParam(body, param, argName, type, context, typeBuilder);
      }
      args.add(argName);
    }
    return needsConfig;
  }

  private void bindRequestParam(
      CodeBlock.Builder body,
      VariableElement param,
      String argName,
      TypeName type,
      MediaContext context,
      TypeSpec.Builder typeBuilder) {
    PathParam pathAnno = param.getAnnotation(PathParam.class);
    if (pathAnno != null) {
      generateLookup(body, "pathParam", pathAnno.value(), argName, type, false);
      emitParameterValidations(body, param, argName, typeBuilder);
      return;
    }
    QueryParam queryAnno = param.getAnnotation(QueryParam.class);
    if (queryAnno != null) {
      generateLookup(body, "queryParam", queryAnno.value(), argName, type, true);
      emitParameterValidations(body, param, argName, typeBuilder);
      return;
    }
    HeaderParam headerAnno = param.getAnnotation(HeaderParam.class);
    if (headerAnno != null) {
      generateLookup(body, "header", headerAnno.value(), argName, type, true);
      emitParameterValidations(body, param, argName, typeBuilder);
      return;
    }
    CookieParam cookieAnno = param.getAnnotation(CookieParam.class);
    if (cookieAnno != null) {
      generateLookup(body, "cookie", cookieAnno.value(), argName, type, true);
      emitParameterValidations(body, param, argName, typeBuilder);
      return;
    }
    if (param.getAnnotation(Body.class) != null) {
      emitBodyRead(body, param, argName, context, typeBuilder);
      return;
    }
    Pagination pagination = param.getAnnotation(Pagination.class);
    if (pagination != null) {
      HttpPrimitivesCodegen.emitPaginationBinding(body, pagination, argName);
      return;
    }
    Part part = param.getAnnotation(Part.class);
    if (part != null) {
      HttpPrimitivesCodegen.emitPartBinding(body, param, part, argName);
      return;
    }
    for (RouteGuardGenerator guard : routeGuards) {
      var binding = guard.generateParameterBinding(param, argName, typeBuilder);
      if (binding.isPresent()) {
        body.add(binding.get());
        return;
      }
    }
  }

  private void emitBodyRead(
      CodeBlock.Builder body,
      VariableElement param,
      String argName,
      MediaContext context,
      TypeSpec.Builder typeBuilder) {
    String fieldName = context.typeToField.get(param.asType().toString());
    MediaGenerator gen = context.typeToGenerator.get(param.asType().toString());
    if (gen != null && fieldName != null) {
      body.add("var $L = $L;\n", argName, gen.generateRead(fieldName, "req", param.asType()));
      emitParameterValidations(body, param, argName, typeBuilder);
    }
  }

  private void emitParameterValidations(
      CodeBlock.Builder body, VariableElement param, String argName, TypeSpec.Builder typeBuilder) {
    for (ParameterValidatorGenerator validator : paramValidators) {
      validator.generateParameterValidation(param, argName, typeBuilder).ifPresent(body::add);
    }
  }

  private void generateLookup(
      CodeBlock.Builder body, String method, String key, String var, TypeName type, boolean opt) {
    TypeName typeToLookup = type.isPrimitive() ? type.box() : type;
    if (!opt) {
      body.add(
          "$T $L = req.$L($S, $T.class).orElseThrow();\n", type, var, method, key, typeToLookup);
      return;
    }
    if (type.toString().startsWith("java.util.Optional")) {
      ParameterizedTypeName ptn = (ParameterizedTypeName) type;
      TypeName genericType = ptn.typeArguments().get(0);
      body.add("$T $L = req.$L($S, $T.class);\n", type, var, method, key, genericType);
    } else if (type.isPrimitive()) {
      body.add(
          "$T $L = req.$L($S, $T.class).orElseThrow();\n", type, var, method, key, typeToLookup);
    } else {
      body.add(
          "$T $L = req.$L($S, $T.class).orElse(null);\n", type, var, method, key, typeToLookup);
    }
  }
}
