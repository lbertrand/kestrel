package io.kestrel.aot.media.json.extension;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.MediaMarker;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeSpec;

/**
 * Kestrel AOT extension that automatically detects POJOs used in JSON routes and bridges them to
 * the underlying Avaje generator.
 */
@AutoService(KestrelAotExtension.class)
public class JsonAotValidationExtension implements KestrelAotExtension {

  private ProcessingEnvironment processingEnv;
  private final Set<String> jsonTypesToImport = new HashSet<>();
  private boolean initialGenerated;

  private static final List<Class<? extends Annotation>> VERBS =
      List.of(Get.class, Post.class, Put.class, Delete.class, Patch.class);

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        Get.class.getName(),
        Post.class.getName(),
        Put.class.getName(),
        Delete.class.getName(),
        Patch.class.getName(),
        "io.kestrel.aot.annotations.Text",
        "io.kestrel.json.Json");
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (var verb : VERBS) {
      for (Element element : roundEnv.getElementsAnnotatedWith(verb)) {
        if (element instanceof ExecutableElement exec) {
          processExecutable(exec);
        }
      }
    }
  }

  private void processExecutable(ExecutableElement exec) {
    TypeElement controller = (TypeElement) exec.getEnclosingElement();

    // Check return type
    List<AnnotationMirror> methodAggregated =
        getPrioritizedMediaAnnotations(null, exec, controller);
    if (isJson(exec.getReturnType(), methodAggregated)) {
      collectJsonTypes(exec.getReturnType());
    }

    // Check @Body params
    for (VariableElement param : exec.getParameters()) {
      if (param.getAnnotation(Body.class) != null) {
        processBodyParam(param, exec, controller);
      }
    }
  }

  private void processBodyParam(
      VariableElement param, ExecutableElement exec, TypeElement controller) {
    List<AnnotationMirror> paramAggregated =
        getPrioritizedMediaAnnotations(param, exec, controller);

    if (isJson(param.asType(), paramAggregated)) {
      collectJsonTypes(param.asType());
    }
  }

  private List<AnnotationMirror> getPrioritizedMediaAnnotations(
      VariableElement param, ExecutableElement method, TypeElement controller) {

    // Priority: Parameter > Method > Class
    List<Element> hierarchy = new ArrayList<>();
    if (param != null) {
      hierarchy.add(param);
    }
    hierarchy.add(method);
    hierarchy.add(controller);

    for (Element e : hierarchy) {
      List<AnnotationMirror> markersAtLevel = new ArrayList<>();
      for (AnnotationMirror ann : e.getAnnotationMirrors()) {
        if (ann.getAnnotationType().asElement().getAnnotation(MediaMarker.class) != null) {
          markersAtLevel.add(ann);
        }
      }
      if (!markersAtLevel.isEmpty()) {
        return markersAtLevel;
      }
    }

    return Collections.emptyList();
  }

  private void collectJsonTypes(TypeMirror typeMirror) {
    if (typeMirror.getKind() != TypeKind.DECLARED) {
      return;
    }

    DeclaredType declaredType = (DeclaredType) typeMirror;
    String rawName = declaredType.asElement().toString();

    if (isCollectionOrOptional(rawName)) {
      unwrapAndCollect(declaredType);
      return;
    }

    if (isJdkType(rawName)) {
      return;
    }

    jsonTypesToImport.add(rawName);
  }

  private boolean isCollectionOrOptional(String rawName) {
    return rawName.startsWith("java.util.List")
        || rawName.startsWith("java.util.Set")
        || rawName.startsWith("java.util.Map")
        || rawName.startsWith("java.util.Optional");
  }

  private void unwrapAndCollect(DeclaredType declaredType) {
    for (TypeMirror arg : declaredType.getTypeArguments()) {
      collectJsonTypes(arg);
    }
  }

  private boolean isJdkType(String rawName) {
    return rawName.startsWith("java.") || rawName.startsWith("javax.");
  }

  private boolean isJson(TypeMirror type, List<AnnotationMirror> annotations) {
    if (!annotations.isEmpty()) {
      return annotations.stream()
          .anyMatch(ann -> "io.kestrel.json.Json".equals(ann.getAnnotationType().toString()));
    }

    return false;
  }

  @Override
  public void generate() throws IOException {}

  @Override
  public void generateInitial() throws IOException {
    if (shouldSkipInitialGeneration()) {
      return;
    }

    String importsList = formatImportsList();

    JavaFile.builder("io.kestrel.generated", createImportsInterface(importsList))
        .build()
        .writeTo(processingEnv.getFiler());

    initialGenerated = true;
  }

  private boolean shouldSkipInitialGeneration() {
    return jsonTypesToImport.isEmpty() || initialGenerated;
  }

  private String formatImportsList() {
    return "{"
        + jsonTypesToImport.stream()
            .map(type -> type + ".class")
            .collect(java.util.stream.Collectors.joining(", "))
        + "}";
  }

  private TypeSpec createImportsInterface(String importsList) {
    return TypeSpec.interfaceBuilder("AvajeJsonImports")
        .addAnnotation(
            AnnotationSpec.builder(ClassName.get("io.avaje.jsonb", "Json", "Import"))
                .addMember("value", "$L", importsList)
                .build())
        .build();
  }
}
