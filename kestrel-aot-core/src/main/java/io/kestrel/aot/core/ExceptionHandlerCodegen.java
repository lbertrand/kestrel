package io.kestrel.aot.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.ExceptionHandler;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.aot.api.MediaGenerator;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;

/** Shared validation and Java 25 pattern-matching switch codegen for {@link ExceptionHandler}. */
final class ExceptionHandlerCodegen {

  static final String KESTREL_REQUEST = "io.kestrel.KestrelRequest";
  static final String KESTREL_RESPONSE = "io.kestrel.KestrelResponse";

  private ExceptionHandlerCodegen() {}

  static boolean isControllerClass(TypeElement owner) {
    if (owner.getAnnotation(Path.class) != null) {
      return true;
    }
    for (Element enclosed : owner.getEnclosedElements()) {
      if (enclosed instanceof ExecutableElement exec && isRouteMethod(exec)) {
        return true;
      }
    }
    return false;
  }

  private static boolean isRouteMethod(ExecutableElement method) {
    return method.getAnnotation(Get.class) != null
        || method.getAnnotation(Post.class) != null
        || method.getAnnotation(Put.class) != null
        || method.getAnnotation(Delete.class) != null
        || method.getAnnotation(Patch.class) != null;
  }

  static boolean validateModifiers(
      ExecutableElement method, TypeElement owner, ProcessingEnvironment env) {
    if (!owner.getModifiers().contains(Modifier.PUBLIC)
        || owner.getModifiers().contains(Modifier.ABSTRACT)) {
      reportError(
          env,
          "@ExceptionHandler enclosing class must be public and concrete: "
              + owner.getQualifiedName(),
          owner);
      return false;
    }
    if (owner.getNestingKind().isNested() && !owner.getModifiers().contains(Modifier.STATIC)) {
      reportError(
          env, "@ExceptionHandler nested class must be static: " + owner.getQualifiedName(), owner);
      return false;
    }
    if (!method.getModifiers().contains(Modifier.PUBLIC)) {
      reportError(
          env, "@ExceptionHandler method must be public: " + method.getSimpleName(), method);
      return false;
    }
    return true;
  }

  static Optional<HandlerMeta> parseAndValidateSignature(
      ExecutableElement method,
      TypeElement owner,
      ProcessingEnvironment env,
      Types typeUtils,
      TypeMirror throwableType) {
    TypeMirror exType = null;
    boolean hasResponse = false;
    List<String> argNames = new ArrayList<>();

    for (VariableElement param : method.getParameters()) {
      TypeMirror paramType = param.asType();
      if (typeUtils.isAssignable(paramType, throwableType)) {
        if (exType != null) {
          reportError(
              env, "@ExceptionHandler method must declare only one Throwable parameter", method);
          return Optional.empty();
        }
        exType = paramType;
        argNames.add("ex");
      } else if (KESTREL_REQUEST.equals(paramType.toString())) {
        argNames.add("req");
      } else if (KESTREL_RESPONSE.equals(paramType.toString())) {
        hasResponse = true;
        argNames.add("res");
      } else {
        reportError(
            env, "Unsupported parameter type in @ExceptionHandler method: " + paramType, param);
        return Optional.empty();
      }
    }

    if (exType == null) {
      reportError(env, "@ExceptionHandler method must declare a Throwable parameter", method);
      return Optional.empty();
    }
    if (method.getReturnType().getKind() != TypeKind.VOID && hasResponse) {
      reportError(
          env,
          "@ExceptionHandler method with a KestrelResponse parameter must return void",
          method);
      return Optional.empty();
    }

    int status = method.getAnnotation(ExceptionHandler.class).status();
    return Optional.of(
        new HandlerMeta(
            owner,
            method,
            exType,
            exceptionDepth(typeUtils, exType),
            status,
            hasResponse,
            List.copyOf(argNames)));
  }

  static List<HandlerMeta> sortBySpecificity(List<HandlerMeta> handlers) {
    return handlers.stream()
        .sorted(
            Comparator.comparingInt(HandlerMeta::depth)
                .reversed()
                .thenComparing(m -> m.exceptionType().toString()))
        .toList();
  }

  static void appendSwitchDispatch(
      MethodSpec.Builder method,
      List<HandlerMeta> sortedHandlers,
      Function<HandlerMeta, String> ownerRefFn,
      MediaContext mediaContext) {
    method.beginControlFlow("if (throwable == null)");
    method.addStatement("return false");
    method.endControlFlow();

    method.beginControlFlow("switch (throwable)");
    boolean catchAll = false;
    for (HandlerMeta meta : sortedHandlers) {
      if ("java.lang.Throwable".equals(meta.exceptionType().toString())) {
        catchAll = true;
      }
      method.addCode("case $T ex -> {\n$>", TypeName.get(meta.exceptionType()));
      method.addCode(buildCaseBody(meta, ownerRefFn.apply(meta), mediaContext));
      method.addCode("return true;\n$<}\n");
    }
    if (!catchAll) {
      method.addCode("default -> {\n$>return false;\n$<}\n");
    }
    method.endControlFlow();
  }

  static Optional<Boolean> prepareScopedHandlers(
      TypeSpec.Builder typeBuilder,
      TypeElement controller,
      MediaContext mediaContext,
      MediaProcessor mediaProcessor,
      ProcessingEnvironment env) {
    Optional<List<HandlerMeta>> scopedOpt = collectScopedHandlers(controller, env);
    if (scopedOpt.isEmpty()) {
      return Optional.empty();
    }
    List<HandlerMeta> scopedHandlers = scopedOpt.get();
    if (scopedHandlers.isEmpty()) {
      return Optional.of(false);
    }
    List<ExecutableElement> scopedMethods =
        scopedHandlers.stream().map(HandlerMeta::method).toList();
    mediaProcessor.collectReturnMediaTypes(typeBuilder, mediaContext, controller, scopedMethods);
    addScopedHelperMethods(typeBuilder, controller, scopedHandlers, mediaContext);
    return Optional.of(true);
  }

  static Optional<List<HandlerMeta>> collectScopedHandlers(
      TypeElement controller, ProcessingEnvironment env) {
    Types typeUtils = env.getTypeUtils();
    TypeMirror throwableType = env.getElementUtils().getTypeElement("java.lang.Throwable").asType();
    List<HandlerMeta> collected = new ArrayList<>();
    Set<String> seenTypes = new HashSet<>();
    boolean failed = false;

    for (Element enclosed : controller.getEnclosedElements()) {
      if (!(enclosed instanceof ExecutableElement exec)
          || exec.getAnnotation(ExceptionHandler.class) == null) {
        continue;
      }
      if (!validateModifiers(exec, controller, env)) {
        failed = true;
        continue;
      }
      Optional<HandlerMeta> parsed =
          parseAndValidateSignature(exec, controller, env, typeUtils, throwableType);
      if (parsed.isEmpty()) {
        failed = true;
        continue;
      }
      HandlerMeta meta = parsed.get();
      if (!seenTypes.add(meta.exceptionType().toString())) {
        reportError(
            env,
            "Duplicate scoped @ExceptionHandler for exception type: " + meta.exceptionType(),
            exec);
        failed = true;
        continue;
      }
      collected.add(meta);
    }
    return failed ? Optional.empty() : Optional.of(List.copyOf(collected));
  }

  static void addScopedHelperMethods(
      TypeSpec.Builder typeBuilder,
      TypeElement controller,
      List<HandlerMeta> scopedHandlers,
      MediaContext mediaContext) {
    List<HandlerMeta> sorted = sortBySpecificity(scopedHandlers);
    MethodSpec.Builder handleMethod =
        MethodSpec.methodBuilder("handleControllerException")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(TypeName.BOOLEAN)
            .addParameter(TypeName.get(controller.asType()), "controller")
            .addParameter(Throwable.class, "throwable")
            .addParameter(ClassName.get("io.kestrel", "KestrelRequest"), "req")
            .addParameter(ClassName.get("io.kestrel", "KestrelResponse"), "res");
    appendSwitchDispatch(handleMethod, sorted, meta -> "controller", mediaContext);
    typeBuilder.addMethod(handleMethod.build());

    MethodSpec rethrowMethod =
        MethodSpec.methodBuilder("rethrowUnhandled")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .addParameter(Throwable.class, "throwable")
            .beginControlFlow("if (throwable instanceof $T re)", RuntimeException.class)
            .addStatement("throw re")
            .endControlFlow()
            .beginControlFlow("if (throwable instanceof $T err)", Error.class)
            .addStatement("throw err")
            .endControlFlow()
            .addStatement("throw new $T(throwable)", RuntimeException.class)
            .build();
    typeBuilder.addMethod(rethrowMethod);
  }

  private static CodeBlock buildCaseBody(
      HandlerMeta meta, String ownerRef, MediaContext mediaContext) {
    CodeBlock call =
        CodeBlock.of(
            "$L.$L($L)",
            ownerRef,
            meta.method().getSimpleName(),
            String.join(", ", meta.argNames()));

    CodeBlock.Builder body = CodeBlock.builder();
    TypeMirror returnType = meta.method().getReturnType();
    if (MediaProcessor.isResponseType(returnType)) {
      MediaProcessor.generateResponseWrite(
          body, call, meta.method(), returnType, mediaContext, "res");
      return body.build();
    }
    if (returnType.getKind() == TypeKind.VOID) {
      body.addStatement("$L", call);
      if (!meta.hasResponseParam()) {
        if (meta.status() == 204) {
          body.addStatement("res.noContent()");
        } else {
          body.addStatement("res.status($L)", meta.status());
          body.addStatement("res.send($S)", "");
        }
      }
      return body.build();
    }

    String typeKey = returnType.toString();
    if ("io.kestrel.ProblemDetail".equals(typeKey)) {
      body.addStatement("res.problem($L)", call);
      return body.build();
    }
    MediaGenerator gen = mediaContext.returnGeneratorFor(meta.method(), returnType);
    String fieldName = mediaContext.returnFieldFor(meta.method(), returnType);
    if (gen != null && fieldName != null) {
      body.addStatement("res.status($L)", meta.status());
      body.add(gen.generateWrite(fieldName, "res", call));
    }
    return body.build();
  }

  private static int exceptionDepth(Types typeUtils, TypeMirror type) {
    int depth = 0;
    Element el = typeUtils.asElement(type);
    while (el instanceof TypeElement te
        && !"java.lang.Object".equals(te.getQualifiedName().toString())) {
      depth++;
      TypeMirror superType = te.getSuperclass();
      el = superType.getKind() == TypeKind.DECLARED ? typeUtils.asElement(superType) : null;
    }
    return depth;
  }

  static void reportError(ProcessingEnvironment env, String message, Element element) {
    env.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  record HandlerMeta(
      TypeElement owner,
      ExecutableElement method,
      TypeMirror exceptionType,
      int depth,
      int status,
      boolean hasResponseParam,
      List<String> argNames) {}
}
