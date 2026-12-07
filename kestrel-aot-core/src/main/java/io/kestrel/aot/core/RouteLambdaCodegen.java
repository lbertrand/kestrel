package io.kestrel.aot.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Sse;
import io.kestrel.aot.api.MediaGenerator;
import io.kestrel.aot.api.RouteGuardGenerator;
import io.kestrel.aot.api.RouteWrapperContext;
import io.kestrel.aot.support.ElementSupport;

import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/**
 * Emits route lambda bodies (guards, wrappers, bulkhead, multipart, parameter binding, controller
 * invocation, return serialization, and 2xx-only {@code Cache-Control} headers) for {@link
 * RouteAnnotationExtension}.
 */
final class RouteLambdaCodegen {

  private RouteLambdaCodegen() {}

  record RouteGenContext(
      TypeElement controller,
      TypeSpec.Builder typeBuilder,
      MethodSpec.Builder constructorBuilder,
      MethodSpec.Builder configureMethod,
      MediaContext mediaContext,
      Map<VariableElement, String> startupRouteVars,
      Map<String, String> collaboratorFields,
      Map<ExecutableElement, String> bulkheadFields,
      boolean hasScopedExceptions,
      RouteParameterCodegen parameterCodegen,
      List<RouteGuardGenerator> routeGuardGenerators) {}

  private record WrapperChain(
      List<UnaryOperator<CodeBlock>> wrappers, String innerReqVar, String innerResVar) {}

  static void emitRoute(
      RouteGenContext ctx, ExecutableElement method, String verb, String fullPath) {
    WrapperChain chain = collectWrappers(ctx, method);
    RouteParameterCodegen.BindingVars vars =
        chain.wrappers().isEmpty()
            ? RouteParameterCodegen.BindingVars.DEFAULT
            : new RouteParameterCodegen.BindingVars(chain.innerReqVar(), chain.innerResVar());

    CodeBlock.Builder innerBody = CodeBlock.builder();
    String bulkheadField = ctx.bulkheadFields().get(method);
    if (bulkheadField != null) {
      innerBody.beginControlFlow("this.$L.executeVoid(() ->", bulkheadField);
    }
    boolean hasMultipart =
        HttpPrimitivesCodegen.beginMultipartIfPresent(innerBody, method, vars.reqVar());
    List<String> args = new ArrayList<>();
    final boolean methodNeedsConfig =
        ctx.parameterCodegen()
            .processParameters(
                innerBody,
                args,
                method,
                ctx.mediaContext(),
                ctx.startupRouteVars(),
                ctx.typeBuilder(),
                vars);
    emitCallAndReturn(ctx, method, innerBody, args, vars.resVar());
    if (hasMultipart) {
      innerBody.endControlFlow();
    }
    if (bulkheadField != null) {
      innerBody.unindent().add("});\n");
    }

    CodeBlock guardedBody = wrapInnerBody(chain.wrappers(), innerBody.build());
    CodeBlock lambdaBody = buildLambdaBody(ctx, method, guardedBody);
    CodeBlock lambda =
        CodeBlock.builder()
            .add(methodNeedsConfig ? "(req, res, config) -> {\n" : "(req, res) -> {\n")
            .indent()
            .add(lambdaBody)
            .unindent()
            .add("}")
            .build();
    ctx.configureMethod().addCode("router.$L($S, $L);\n", verb, fullPath, lambda);
  }

  private static void emitCallAndReturn(
      RouteGenContext ctx,
      ExecutableElement method,
      CodeBlock.Builder innerBody,
      List<String> args,
      String resVar) {
    CodeBlock methodCall =
        CodeBlock.of("controller.$L($L)", method.getSimpleName(), String.join(", ", args));
    if (method.getAnnotation(Sse.class) != null) {
      HttpPrimitivesCodegen.emitSseCall(innerBody, methodCall, resVar);
    } else {
      String cacheHeader = HttpCachingCodegen.resolveHeaderValue(ctx.controller(), method);
      processReturn(innerBody, method, methodCall, ctx.mediaContext(), cacheHeader, resVar);
    }
  }

  private static CodeBlock wrapInnerBody(List<UnaryOperator<CodeBlock>> wrappers, CodeBlock inner) {
    CodeBlock result = inner;
    for (int i = wrappers.size() - 1; i >= 0; i--) {
      result = wrappers.get(i).apply(result);
    }
    return result;
  }

  private static CodeBlock buildLambdaBody(
      RouteGenContext ctx, ExecutableElement method, CodeBlock guardedBody) {
    CodeBlock.Builder lambdaBody = CodeBlock.builder();
    if (ctx.hasScopedExceptions()) {
      lambdaBody.beginControlFlow("try");
    }
    for (RouteGuardGenerator guard : ctx.routeGuardGenerators()) {
      guard
          .generateRouteGuard(ctx.controller(), method, ctx.typeBuilder(), ctx.collaboratorFields())
          .ifPresent(lambdaBody::add);
    }
    lambdaBody.add(guardedBody);
    if (ctx.hasScopedExceptions()) {
      lambdaBody
          .nextControlFlow("catch (Throwable kestrelThrown)")
          .beginControlFlow("if (!handleControllerException(controller, kestrelThrown, req, res))")
          .addStatement("rethrowUnhandled(kestrelThrown)")
          .endControlFlow()
          .endControlFlow();
    }
    return lambdaBody.build();
  }

  private static WrapperChain collectWrappers(RouteGenContext ctx, ExecutableElement method) {
    List<UnaryOperator<CodeBlock>> wrappers = new ArrayList<>();
    String currentReq = "req";
    String currentRes = "res";
    for (RouteGuardGenerator guard : ctx.routeGuardGenerators()) {
      int idx = wrappers.size();
      String nextReq = idx == 0 ? "kestrelInnerReq" : "kestrelInnerReq" + idx;
      String nextRes = idx == 0 ? "kestrelInnerRes" : "kestrelInnerRes" + idx;
      RouteWrapperContext wrapperCtx =
          new RouteWrapperContext(
              ctx.typeBuilder(),
              ctx.constructorBuilder(),
              ctx.collaboratorFields(),
              currentReq,
              currentRes,
              nextReq,
              nextRes);
      Optional<UnaryOperator<CodeBlock>> wrapper =
          guard.generateRouteWrapper(ctx.controller(), method, wrapperCtx);
      if (wrapper.isPresent()) {
        wrappers.add(wrapper.get());
        currentReq = nextReq;
        currentRes = nextRes;
      }
    }
    return new WrapperChain(wrappers, currentReq, currentRes);
  }

  private static void processReturn(
      CodeBlock.Builder body,
      ExecutableElement method,
      CodeBlock methodCall,
      MediaContext context,
      @Nullable String cacheHeader,
      String resVar) {
    TypeMirror returnType = method.getReturnType();
    if (MediaProcessor.isResponseType(returnType)) {
      emitResponseReturn(body, method, methodCall, context, cacheHeader, resVar, returnType);
      return;
    }
    if (ElementSupport.isOptional(returnType)) {
      emitOptionalReturn(body, method, methodCall, context, cacheHeader, resVar, returnType);
      return;
    }
    if (returnType.getKind() == TypeKind.VOID) {
      emitVoidReturn(body, method, methodCall, cacheHeader, resVar);
      return;
    }
    MediaGenerator gen = context.returnGeneratorFor(method, returnType);
    String fieldName = context.returnFieldFor(method, returnType);
    if (gen != null && fieldName != null) {
      boolean isProblemDetail = ElementSupport.isType(returnType, "io.kestrel.ProblemDetail");
      if (cacheHeader != null && !isProblemDetail) {
        body.addStatement("var kestrelResult = $L", methodCall);
        HttpCachingCodegen.emitCacheControlHeader(body, cacheHeader, resVar);
        generateWrite(
            body, method, gen, fieldName, returnType, CodeBlock.of("kestrelResult"), resVar);
      } else {
        generateWrite(body, method, gen, fieldName, returnType, methodCall, resVar);
      }
    }
  }

  private static void emitResponseReturn(
      CodeBlock.Builder body,
      ExecutableElement method,
      CodeBlock methodCall,
      MediaContext context,
      @Nullable String cacheHeader,
      String resVar,
      TypeMirror returnType) {
    MediaProcessor.generateResponseWrite(
        body, methodCall, method, returnType, context, resVar, cacheHeader);
  }

  private static void emitOptionalReturn(
      CodeBlock.Builder body,
      ExecutableElement method,
      CodeBlock methodCall,
      MediaContext context,
      @Nullable String cacheHeader,
      String resVar,
      TypeMirror returnType) {
    body.add("var kestrelResultOpt = $L;\n", methodCall);
    body.beginControlFlow("if (kestrelResultOpt.isPresent())");
    TypeMirror actualType = ElementSupport.unwrapOptional(returnType);
    if (!ElementSupport.isType(actualType, "io.kestrel.ProblemDetail")) {
      HttpCachingCodegen.emitCacheControlHeader(body, cacheHeader, resVar);
    }
    MediaGenerator gen = context.returnGeneratorFor(method, actualType);
    String fieldName = context.returnFieldFor(method, actualType);
    if (gen != null && fieldName != null) {
      generateWrite(
          body, method, gen, fieldName, actualType, CodeBlock.of("kestrelResultOpt.get()"), resVar);
    }
    body.nextControlFlow("else");
    body.addStatement("$L.notFound()", resVar);
    body.endControlFlow();
  }

  private static void emitVoidReturn(
      CodeBlock.Builder body,
      ExecutableElement method,
      CodeBlock methodCall,
      @Nullable String cacheHeader,
      String resVar) {
    if (hasKestrelResponseParam(method)) {
      body.addStatement("$L", methodCall);
    } else {
      body.addStatement("$L", methodCall);
      HttpCachingCodegen.emitCacheControlHeader(body, cacheHeader, resVar);
      body.addStatement("$L.noContent()", resVar);
    }
  }

  private static boolean hasKestrelResponseParam(ExecutableElement method) {
    return method.getParameters().stream()
        .anyMatch(p -> ElementSupport.isType(p.asType(), "io.kestrel.KestrelResponse"));
  }

  private static void generateWrite(
      CodeBlock.Builder body,
      ExecutableElement method,
      MediaGenerator gen,
      String fieldName,
      TypeMirror type,
      CodeBlock value,
      String resVar) {
    if ("io.kestrel.ProblemDetail".equals(type.toString())) {
      body.addStatement("$L.problem($L)", resVar, value);
      return;
    }
    int status = method.getAnnotation(Post.class) != null ? 201 : 200;
    body.addStatement("$L.status($L)", resVar, status);
    body.add(gen.generateWrite(fieldName, resVar, value));
  }
}
