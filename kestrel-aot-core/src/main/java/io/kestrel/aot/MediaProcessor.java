package io.kestrel.aot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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

import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;

class MediaProcessor {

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
      TypeMirror returnType = method.getReturnType();
      if (returnType.getKind() != TypeKind.VOID && !hasKestrelResponseParam(method)) {
        TypeMirror actual = unwrapOptional(returnType);
        registerMediaType(typeBuilder, context, actual, null, method, controller);
      }
    }
    return context;
  }

  void collectReturnMediaTypes(
      TypeSpec.Builder typeBuilder,
      MediaContext context,
      TypeElement owner,
      List<ExecutableElement> methods) {
    for (var method : methods) {
      TypeMirror returnType = method.getReturnType();
      if (returnType.getKind() != TypeKind.VOID && !hasKestrelResponseParam(method)) {
        TypeMirror actual = unwrapOptional(returnType);
        registerMediaType(typeBuilder, context, actual, null, method, owner);
      }
    }
  }

  private void registerMediaType(
      TypeSpec.Builder typeBuilder,
      MediaContext context,
      TypeMirror type,
      VariableElement param,
      ExecutableElement method,
      TypeElement controller) {
    String typeKey = type.toString();
    if (!context.typeToField.containsKey(typeKey)) {
      List<AnnotationMirror> aggregated = getPrioritizedMediaAnnotations(param, method, controller);
      MediaGenerator gen = findGenerator(type, aggregated);
      if (gen != null) {
        String fieldName = getAdapterName(type);
        context.typeToField.put(typeKey, fieldName);
        context.typeToGenerator.put(typeKey, gen);
        gen.generateStaticField(fieldName, type).ifPresent(typeBuilder::addField);
      }
    }
  }

  private TypeMirror unwrapOptional(TypeMirror type) {
    if (type.toString().startsWith("java.util.Optional")) {
      if (type instanceof DeclaredType dt && !dt.getTypeArguments().isEmpty()) {
        return dt.getTypeArguments().get(0);
      }
    }
    return type;
  }

  private boolean hasKestrelResponseParam(ExecutableElement method) {
    return method.getParameters().stream()
        .anyMatch(p -> TypeName.get(p.asType()).toString().contains("KestrelResponse"));
  }

  private List<AnnotationMirror> getPrioritizedMediaAnnotations(
      VariableElement param, ExecutableElement method, TypeElement controller) {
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
        return markers;
      }
    }
    return Collections.emptyList();
  }

  private MediaGenerator findGenerator(
      TypeMirror type, List<? extends AnnotationMirror> annotations) {
    List<MediaGenerator> supported =
        mediaGenerators.stream().filter(g -> g.supports(type, annotations)).toList();

    if (supported.isEmpty()) {
      processingEnv
          .getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "No media support found for "
                  + type
                  + ". Did you forget a media annotation (e.g. @Json) or a dependency?");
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
                      .collect(Collectors.joining(", ")));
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
            .toUpperCase();
    return name.replaceAll("__+", "_").replaceAll("^_", "").replaceAll("_$", "") + "_ADAPTER";
  }
}
