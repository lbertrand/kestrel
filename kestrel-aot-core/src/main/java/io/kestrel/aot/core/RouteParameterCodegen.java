package io.kestrel.aot.core;

import java.util.List;
import java.util.Map;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import javax.tools.Diagnostic;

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
import io.kestrel.aot.support.ElementSupport;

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

  record BindingVars(String reqVar, String resVar) {
    static final BindingVars DEFAULT = new BindingVars("req", "res");
  }

  boolean processParameters(
      CodeBlock.Builder body,
      List<String> args,
      ExecutableElement method,
      MediaContext context,
      Map<VariableElement, String> startupRouteVars,
      TypeSpec.Builder typeBuilder) {
    return processParameters(
        body, args, method, context, startupRouteVars, typeBuilder, BindingVars.DEFAULT);
  }

  boolean processParameters(
      CodeBlock.Builder body,
      List<String> args,
      ExecutableElement method,
      MediaContext context,
      Map<VariableElement, String> startupRouteVars,
      TypeSpec.Builder typeBuilder,
      BindingVars vars) {
    String reqVar = vars.reqVar();
    String resVar = vars.resVar();
    boolean needsConfig = false;
    for (VariableElement param : method.getParameters()) {
      String argName = "kestrelParam_" + param.getSimpleName();
      if (startupRouteVars.containsKey(param)) {
        argName = startupRouteVars.get(param);
      } else if (param.getAnnotation(Value.class) != null) {
        needsConfig = true;
        ConfigCodegen.emitValueInjection(
            body, argName, "config", param, param.getAnnotation(Value.class), processingEnv);
      } else if (ElementSupport.isType(param.asType(), "io.kestrel.KestrelResponse")) {
        argName = resVar;
      } else if (ElementSupport.isType(param.asType(), "io.kestrel.KestrelRequest")) {
        argName = reqVar;
      } else if (ElementSupport.isType(param.asType(), HttpPrimitivesCodegen.SSE_EMITTER_FQN)) {
        argName = "kestrelSse";
      } else if (ElementSupport.isType(param.asType(), HttpPrimitivesCodegen.MULTIPART_FORM_FQN)) {
        argName = "kestrelMultipart";
      } else {
        bindRequestParam(body, param, argName, context, typeBuilder, reqVar);
      }
      args.add(argName);
    }
    return needsConfig;
  }

  private void bindRequestParam(
      CodeBlock.Builder body,
      VariableElement param,
      String argName,
      MediaContext context,
      TypeSpec.Builder typeBuilder,
      String reqVar) {
    PathParam pathAnno = param.getAnnotation(PathParam.class);
    if (pathAnno != null) {
      generateLookup(body, reqVar, "pathParam", pathAnno.value(), argName, param, false);
      emitParameterValidations(body, param, argName, typeBuilder);
      return;
    }
    QueryParam queryAnno = param.getAnnotation(QueryParam.class);
    if (queryAnno != null) {
      generateLookup(body, reqVar, "queryParam", queryAnno.value(), argName, param, true);
      emitParameterValidations(body, param, argName, typeBuilder);
      return;
    }
    HeaderParam headerAnno = param.getAnnotation(HeaderParam.class);
    if (headerAnno != null) {
      generateLookup(body, reqVar, "header", headerAnno.value(), argName, param, true);
      emitParameterValidations(body, param, argName, typeBuilder);
      return;
    }
    CookieParam cookieAnno = param.getAnnotation(CookieParam.class);
    if (cookieAnno != null) {
      generateLookup(body, reqVar, "cookie", cookieAnno.value(), argName, param, true);
      emitParameterValidations(body, param, argName, typeBuilder);
      return;
    }
    if (param.getAnnotation(Body.class) != null) {
      emitBodyRead(body, param, argName, context, typeBuilder, reqVar);
      return;
    }
    Pagination pagination = param.getAnnotation(Pagination.class);
    if (pagination != null) {
      HttpPrimitivesCodegen.emitPaginationBinding(body, pagination, argName, reqVar);
      return;
    }
    Part part = param.getAnnotation(Part.class);
    if (part != null) {
      HttpPrimitivesCodegen.emitPartBinding(body, param, part, argName);
      emitParameterValidations(body, param, argName, typeBuilder);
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
      TypeSpec.Builder typeBuilder,
      String reqVar) {
    String fieldName = context.fieldFor(param, param.asType());
    MediaGenerator gen = context.generatorFor(param, param.asType());
    if (gen != null && fieldName != null) {
      body.add("var $L = $L;\n", argName, gen.generateRead(fieldName, reqVar, param.asType()));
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
      CodeBlock.Builder body,
      String reqVar,
      String method,
      String key,
      String var,
      VariableElement param,
      boolean opt) {
    TypeName type = TypeName.get(param.asType());
    TypeName typeToLookup = type.isPrimitive() ? type.box() : type;
    if (!opt) {
      body.add(
          "$T $L = $L.$L($S, $T.class).orElseThrow();\n",
          type,
          var,
          reqVar,
          method,
          key,
          typeToLookup);
      return;
    }
    if (ElementSupport.isRawOptional(param.asType())) {
      processingEnv
          .getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "Raw Optional parameter is not supported; specify Optional<T>",
              param);
      return;
    }
    if (ElementSupport.isOptional(param.asType()) && type instanceof ParameterizedTypeName ptn) {
      TypeName genericType = ptn.typeArguments().get(0);
      body.add("$T $L = $L.$L($S, $T.class);\n", type, var, reqVar, method, key, genericType);
    } else if (type.isPrimitive()) {
      body.add(
          "$T $L = $L.$L($S, $T.class).orElseThrow();\n",
          type,
          var,
          reqVar,
          method,
          key,
          typeToLookup);
    } else {
      body.add(
          "$T $L = $L.$L($S, $T.class).orElse(null);\n",
          type,
          var,
          reqVar,
          method,
          key,
          typeToLookup);
    }
  }
}
