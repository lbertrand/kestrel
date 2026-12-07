package io.kestrel.aot.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.MediaMarker;
import io.kestrel.aot.api.MediaGenerator;
import io.kestrel.aot.support.ElementSupport;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

class MediaProcessor {

  private static final ClassName RESPONSE_CLASS = ClassName.get("io.kestrel", "Response");

  private final ProcessingEnvironment processingEnv;
  private final List<MediaGenerator> mediaGenerators;

  MediaProcessor(ProcessingEnvironment processingEnv, List<MediaGenerator> mediaGenerators) {
    this.processingEnv = processingEnv;
    this.mediaGenerators = mediaGenerators;
  }

  MediaContext collectMediaTypes(
      TypeSpec.Builder typeBuilder, TypeElement controller, List<ExecutableElement> methods) {
    MediaContext context = new MediaContext();
    for (var method : methods) {
      for (var param : method.getParameters()) {
        if (param.getAnnotation(Body.class) != null) {
          registerMediaType(typeBuilder, context, param.asType(), param, method, controller);
        }
      }
      registerReturnType(typeBuilder, context, controller, method);
    }
    return context;
  }

  void collectReturnMediaTypes(
      TypeSpec.Builder typeBuilder,
      MediaContext context,
      TypeElement owner,
      List<ExecutableElement> methods) {
    for (var method : methods) {
      registerReturnType(typeBuilder, context, owner, method);
    }
  }

  private void registerReturnType(
      TypeSpec.Builder typeBuilder,
      MediaContext context,
      TypeElement owner,
      ExecutableElement method) {
    TypeMirror returnType = method.getReturnType();
    if (returnType.getKind() == TypeKind.VOID || hasKestrelResponseParam(method)) {
      return;
    }
    if (isResponseType(returnType)) {
      unwrapResponseBodyType(returnType)
          .ifPresent(
              bodyType -> registerMediaType(typeBuilder, context, bodyType, null, method, owner));
      return;
    }
    TypeMirror actual = unwrapOptional(returnType);
    registerMediaType(typeBuilder, context, actual, null, method, owner);
  }

  static boolean isResponseType(TypeMirror type) {
    return type instanceof DeclaredType dt
        && dt.asElement() instanceof TypeElement te
        && "io.kestrel.Response".equals(te.getQualifiedName().toString());
  }

  static Optional<TypeMirror> unwrapResponseBodyType(TypeMirror type) {
    if (type instanceof DeclaredType dt && dt.getTypeArguments().size() == 1) {
      TypeMirror arg = dt.getTypeArguments().get(0);
      if (arg.getKind() != TypeKind.WILDCARD && !"java.lang.Void".equals(arg.toString())) {
        return Optional.of(arg);
      }
    }
    return Optional.empty();
  }

  static void generateResponseWrite(
      CodeBlock.Builder body,
      CodeBlock valueExpression,
      ExecutableElement method,
      TypeMirror returnType,
      MediaContext context,
      String resVar) {
    generateResponseWrite(body, valueExpression, method, returnType, context, resVar, null);
  }

  static void generateResponseWrite(
      CodeBlock.Builder body,
      CodeBlock valueExpression,
      ExecutableElement method,
      TypeMirror returnType,
      MediaContext context,
      String resVar,
      @Nullable String cacheHeader) {
    Optional<TypeMirror> bodyTypeOpt = unwrapResponseBodyType(returnType);
    MediaGenerator gen = bodyTypeOpt.map(bt -> context.returnGeneratorFor(method, bt)).orElse(null);
    if (gen != null) {
      body.addStatement("var kestrelResponse = $L", valueExpression);
    } else {
      body.addStatement("$T<?> kestrelResponse = $L", RESPONSE_CLASS, valueExpression);
    }
    body.addStatement("$L.status(kestrelResponse.status())", resVar);
    body.addStatement(
        "kestrelResponse.allHeaders().forEach((k, vals) -> vals.forEach(v -> $L.header(k, v)))",
        resVar);
    if (cacheHeader != null) {
      body.beginControlFlow(
          "if (kestrelResponse.status() >= 200 && kestrelResponse.status() < 300"
              + " && !kestrelResponse.hasHeader($T.CACHE_CONTROL))",
          HttpCachingCodegen.HTTP_HEADER_NAMES);
      HttpCachingCodegen.emitCacheControlHeader(body, cacheHeader, resVar);
      body.endControlFlow();
    }
    String fieldName = bodyTypeOpt.map(bt -> context.returnFieldFor(method, bt)).orElse(null);
    if (gen != null && fieldName != null) {
      body.beginControlFlow("if (kestrelResponse.body() != null)");
      body.add(gen.generateWrite(fieldName, resVar, CodeBlock.of("kestrelResponse.body()")));
      body.nextControlFlow("else");
      body.addStatement("$L.send()", resVar);
      body.endControlFlow();
    } else {
      body.addStatement("$L.send()", resVar);
    }
  }

  private void registerMediaType(
      TypeSpec.Builder typeBuilder,
      MediaContext context,
      TypeMirror type,
      @Nullable VariableElement param,
      ExecutableElement method,
      TypeElement controller) {
    List<AnnotationMirror> aggregated = getPrioritizedMediaAnnotations(param, method, controller);
    Element errorTarget = param != null ? param : method;
    MediaGenerator gen = findGenerator(type, aggregated, errorTarget);
    if (gen != null) {
      context.register(type, gen, getAdapterName(type), param, method, typeBuilder);
    }
  }

  private TypeMirror unwrapOptional(TypeMirror type) {
    return ElementSupport.unwrapOptional(type);
  }

  private boolean hasKestrelResponseParam(ExecutableElement method) {
    return method.getParameters().stream()
        .anyMatch(p -> ElementSupport.isType(p.asType(), "io.kestrel.KestrelResponse"));
  }

  private List<AnnotationMirror> getPrioritizedMediaAnnotations(
      @org.jspecify.annotations.Nullable VariableElement param,
      ExecutableElement method,
      TypeElement controller) {
    List<Element> elements = new ArrayList<>();
    if (param != null) {
      elements.add(param);
    }
    elements.add(method);
    elements.add(controller);
    for (Element e : elements) {
      List<AnnotationMirror> markers = new ArrayList<>();
      for (AnnotationMirror ann : e.getAnnotationMirrors()) {
        boolean isMarker =
            ann.getAnnotationType().asElement().getAnnotationMirrors().stream()
                .anyMatch(
                    m -> m.getAnnotationType().toString().equals(MediaMarker.class.getName()));

        if (isMarker) {
          markers.add(ann);
        }
      }

      if (!markers.isEmpty()) {
        return List.copyOf(markers);
      }
    }
    return List.of();
  }

  private @Nullable MediaGenerator findGenerator(
      TypeMirror type, List<? extends AnnotationMirror> annotations, Element errorTarget) {
    List<MediaGenerator> supported =
        mediaGenerators.stream().filter(g -> g.supports(type, annotations)).toList();

    if (supported.isEmpty()) {
      processingEnv
          .getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "No media support found for "
                  + type
                  + ". Did you forget a media annotation (e.g. @Json) or a dependency?",
              errorTarget);
      return null;
    }
    if (supported.size() > 1) {
      processingEnv
          .getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "Ambiguous media support for "
                  + type
                  + ". Multiple generators claimed support: "
                  + supported.stream()
                      .map(g -> g.getClass().getSimpleName())
                      .collect(Collectors.joining(", ")),
              errorTarget);
      return null;
    }
    return supported.get(0);
  }

  private String getAdapterName(TypeMirror type) {
    String typeStr = type.toString();
    String simplified = typeStr.replaceAll("[a-zA-Z_][a-zA-Z0-9_.]*\\.", "");
    String name =
        simplified
            .replace("<", "_")
            .replace(">", "")
            .replace(",", "_")
            .replace("[]", "_ARRAY")
            .replaceAll("([a-z])([A-Z])", "$1_$2")
            .toUpperCase(Locale.ROOT);
    return name.replaceAll("__+", "_").replaceAll("^_", "").replaceAll("_$", "") + "_ADAPTER";
  }
}
