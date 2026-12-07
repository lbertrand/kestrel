package io.kestrel.aot.core;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.Multipart;
import io.kestrel.aot.annotations.Pagination;
import io.kestrel.aot.annotations.Part;
import io.kestrel.aot.annotations.Sse;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;

/**
 * Compile-time validator and codegen helper for {@link Pagination}, {@link Sse}, {@link Multipart},
 * and {@link Part} in AOT route handlers.
 */
final class HttpPrimitivesCodegen {

  static final String PAGE_REQUEST_FQN = "io.kestrel.PageRequest";
  static final String SSE_EMITTER_FQN = "io.kestrel.http.SseEmitter";
  static final String MULTIPART_FORM_FQN = "io.kestrel.http.MultipartForm";
  static final String MULTIPART_PART_FQN = "io.kestrel.http.MultipartPart";

  private static final ClassName PAGE_REQUEST_CLASS = ClassName.get("io.kestrel", "PageRequest");
  private static final ClassName MULTIPART_PART_CLASS =
      ClassName.get("io.kestrel.http", "MultipartPart");
  private static final String OPT_PART = "java.util.Optional<" + MULTIPART_PART_FQN + ">";
  private static final String LIST_PART = "java.util.List<" + MULTIPART_PART_FQN + ">";
  private static final String OPT_STRING = "java.util.Optional<java.lang.String>";

  private HttpPrimitivesCodegen() {}

  static void validateMethod(String verb, ExecutableElement method, ProcessingEnvironment env) {
    Sse sse = method.getAnnotation(Sse.class);
    Multipart multipart = method.getAnnotation(Multipart.class);
    if (sse != null) {
      validateSse(verb, method, multipart != null, env);
    }
    if (multipart != null) {
      validateMultipart(verb, method, multipart, env);
    }
    for (VariableElement param : method.getParameters()) {
      validateParam(param, sse != null, multipart != null, env);
    }
  }

  private static void validateSse(
      String verb, ExecutableElement method, boolean hasMultipart, ProcessingEnvironment env) {
    if (!"get".equals(verb)) {
      error(env, method, "@Sse is only supported on @Get route methods");
    }
    if (method.getReturnType().getKind() != TypeKind.VOID) {
      error(env, method, "@Sse route method '" + method.getSimpleName() + "' must return void");
    }
    if (hasMultipart) {
      error(env, method, "@Sse cannot be combined with @Multipart");
    }
    long emitterCount =
        method.getParameters().stream()
            .filter(p -> SSE_EMITTER_FQN.equals(p.asType().toString()))
            .count();
    if (emitterCount != 1) {
      error(
          env,
          method,
          "@Sse route method '"
              + method.getSimpleName()
              + "' must declare exactly one SseEmitter parameter");
    }
  }

  private static void validateMultipart(
      String verb, ExecutableElement method, Multipart multipart, ProcessingEnvironment env) {
    if ("get".equals(verb)) {
      error(env, method, "@Multipart is not supported on @Get route methods");
    }
    if (multipart.maxBytes() < 1) {
      error(env, method, "@Multipart maxBytes must be >= 1: " + multipart.maxBytes());
    }
    if (multipart.maxParts() < 1) {
      error(env, method, "@Multipart maxParts must be >= 1: " + multipart.maxParts());
    }
    boolean hasBody =
        method.getParameters().stream().anyMatch(p -> p.getAnnotation(Body.class) != null);
    if (hasBody) {
      error(env, method, "@Multipart cannot be combined with @Body");
    }
  }

  private static void validateParam(
      VariableElement param, boolean hasSse, boolean hasMultipart, ProcessingEnvironment env) {
    String typeStr = param.asType().toString();
    Pagination pagination = param.getAnnotation(Pagination.class);
    if (pagination != null) {
      validatePaginationParam(param, pagination, typeStr, env);
    }
    if (SSE_EMITTER_FQN.equals(typeStr) && !hasSse) {
      error(env, param, "SseEmitter parameter requires @Sse on the route method");
    }
    if (MULTIPART_FORM_FQN.equals(typeStr) && !hasMultipart) {
      error(env, param, "MultipartForm parameter requires @Multipart on the route method");
    }
    Part part = param.getAnnotation(Part.class);
    if (part != null) {
      validatePartParam(param, part, typeStr, hasMultipart, env);
    }
  }

  private static void validatePaginationParam(
      VariableElement param, Pagination pagination, String typeStr, ProcessingEnvironment env) {
    if (!PAGE_REQUEST_FQN.equals(typeStr)) {
      error(
          env,
          param,
          "@Pagination parameter must have type io.kestrel.PageRequest, found: " + typeStr);
    }
    if (pagination.defaultLimit() < 1 || pagination.maxLimit() < 1) {
      error(env, param, "@Pagination defaultLimit and maxLimit must be >= 1");
    } else if (pagination.defaultLimit() > pagination.maxLimit()) {
      error(
          env,
          param,
          "@Pagination defaultLimit ("
              + pagination.defaultLimit()
              + ") must be <= maxLimit ("
              + pagination.maxLimit()
              + ")");
    }
  }

  private static void validatePartParam(
      VariableElement param,
      Part part,
      String typeStr,
      boolean hasMultipart,
      ProcessingEnvironment env) {
    if (!hasMultipart) {
      error(env, param, "@Part parameter requires @Multipart on the route method");
    }
    if (part.value().isBlank()) {
      error(env, param, "@Part value must not be blank");
    }
    if (!isSupportedPartType(typeStr)) {
      error(
          env,
          param,
          "@Part parameter type must be MultipartPart, Optional<MultipartPart>,"
              + " List<MultipartPart>, String, or Optional<String>, found: "
              + typeStr);
    }
  }

  private static boolean isSupportedPartType(String typeStr) {
    return MULTIPART_PART_FQN.equals(typeStr)
        || OPT_PART.equals(typeStr)
        || LIST_PART.equals(typeStr)
        || "java.lang.String".equals(typeStr)
        || OPT_STRING.equals(typeStr);
  }

  static void emitPaginationBinding(CodeBlock.Builder body, Pagination ann, String argName) {
    emitPaginationBinding(body, ann, argName, "req");
  }

  static void emitPaginationBinding(
      CodeBlock.Builder body, Pagination ann, String argName, String reqVar) {
    body.add(
        "$T $L = $T.fromQuery($L, $L, $L);\n",
        PAGE_REQUEST_CLASS,
        argName,
        PAGE_REQUEST_CLASS,
        reqVar,
        ann.defaultLimit(),
        ann.maxLimit());
  }

  static void emitPartBinding(
      CodeBlock.Builder body, VariableElement param, Part part, String argName) {
    String typeStr = param.asType().toString();
    String name = part.value();
    if (MULTIPART_PART_FQN.equals(typeStr)) {
      body.add(
          "$T $L = kestrelMultipart.part($S).orElseThrow(() -> new"
              + " IllegalArgumentException($S));\n",
          MULTIPART_PART_CLASS,
          argName,
          name,
          "Missing required multipart part: " + name);
    } else if (OPT_PART.equals(typeStr)) {
      body.add("var $L = kestrelMultipart.part($S);\n", argName, name);
    } else if (LIST_PART.equals(typeStr)) {
      body.add("var $L = kestrelMultipart.parts($S);\n", argName, name);
    } else if ("java.lang.String".equals(typeStr)) {
      body.add(
          "String $L = kestrelMultipart.field($S).orElseThrow(() -> new"
              + " IllegalArgumentException($S));\n",
          argName,
          name,
          "Missing required multipart field: " + name);
    } else {
      body.add("var $L = kestrelMultipart.field($S);\n", argName, name);
    }
  }

  static boolean beginMultipartIfPresent(CodeBlock.Builder body, ExecutableElement method) {
    return beginMultipartIfPresent(body, method, "req");
  }

  static boolean beginMultipartIfPresent(
      CodeBlock.Builder body, ExecutableElement method, String reqVar) {
    Multipart multipart = method.getAnnotation(Multipart.class);
    if (multipart == null) {
      return false;
    }
    body.beginControlFlow(
        "try (var kestrelMultipart = $L.multipart($LL, $L))",
        reqVar,
        multipart.maxBytes(),
        multipart.maxParts());
    return true;
  }

  static void emitSseCall(CodeBlock.Builder body, CodeBlock methodCall) {
    emitSseCall(body, methodCall, "res");
  }

  static void emitSseCall(CodeBlock.Builder body, CodeBlock methodCall, String resVar) {
    body.beginControlFlow("$L.sse(kestrelSse ->", resVar);
    body.addStatement("$L", methodCall);
    body.unindent().add("});\n");
  }

  private static void error(
      ProcessingEnvironment env, javax.lang.model.element.Element element, String message) {
    env.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }
}
