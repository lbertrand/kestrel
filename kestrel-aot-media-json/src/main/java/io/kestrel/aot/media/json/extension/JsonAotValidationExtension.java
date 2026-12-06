package io.kestrel.aot.media.json.extension;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.ExceptionHandler;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.MediaMarker;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.aot.support.AbstractKestrelAotExtension;
import io.kestrel.aot.support.ElementSupport;
import io.kestrel.json.Json;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/**
 * Kestrel AOT extension that automatically detects POJOs/records used in JSON routes or marked with
 * {@link Json} and bridges them to Avaje JsonB compile-time code generation.
 */
@AutoService(KestrelAotExtension.class)
public class JsonAotValidationExtension extends AbstractKestrelAotExtension {

  private static final List<Class<? extends Annotation>> VERBS =
      List.of(Get.class, Post.class, Put.class, Delete.class, Patch.class);

  private final Set<String> jsonTypesToImport = new TreeSet<>();
  private final Set<String> emittedTypes = new HashSet<>();
  private int generatedRound;

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        Get.class.getName(),
        Post.class.getName(),
        Put.class.getName(),
        Delete.class.getName(),
        Patch.class.getName(),
        ExceptionHandler.class.getName(),
        "io.kestrel.aot.annotations.Text",
        Json.class.getName());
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
    for (Element element : roundEnv.getElementsAnnotatedWith(ExceptionHandler.class)) {
      if (element instanceof ExecutableElement exec) {
        processExecutable(exec);
      }
    }
    for (Element element : roundEnv.getElementsAnnotatedWith(Json.class)) {
      if (element instanceof TypeElement typeElement && !isHandlerContainer(typeElement)) {
        jsonTypesToImport.add(typeElement.getQualifiedName().toString());
      }
    }
  }

  private boolean isHandlerContainer(TypeElement typeElement) {
    if (typeElement.getAnnotation(Path.class) != null) {
      return true;
    }
    return typeElement.getEnclosedElements().stream()
        .filter(ExecutableElement.class::isInstance)
        .anyMatch(this::isRouteOrExceptionMethod);
  }

  private boolean isRouteOrExceptionMethod(Element element) {
    return VERBS.stream().anyMatch(verb -> element.getAnnotation(verb) != null)
        || element.getAnnotation(ExceptionHandler.class) != null;
  }

  private void processExecutable(ExecutableElement exec) {
    if (!(exec.getEnclosingElement() instanceof TypeElement controller)) {
      return;
    }

    // Check return type
    List<AnnotationMirror> methodAggregated =
        getPrioritizedMediaAnnotations(null, exec, controller);
    if (isJson(methodAggregated)) {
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

    if (isJson(paramAggregated)) {
      collectJsonTypes(param.asType());
    }
  }

  private List<AnnotationMirror> getPrioritizedMediaAnnotations(
      @Nullable VariableElement param, ExecutableElement method, TypeElement controller) {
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
        return List.copyOf(markersAtLevel);
      }
    }

    return List.of();
  }

  private void collectJsonTypes(TypeMirror typeMirror) {
    if (typeMirror instanceof ArrayType arrayType) {
      collectJsonTypes(arrayType.getComponentType());
      return;
    }
    if (typeMirror.getKind() != TypeKind.DECLARED) {
      return;
    }

    DeclaredType declaredType = (DeclaredType) typeMirror;
    String rawName = declaredType.asElement().toString();

    if (isWrapperOrCollection(rawName)) {
      unwrapAndCollect(declaredType);
      return;
    }

    if (isJdkType(rawName) || "io.kestrel.ProblemDetail".equals(rawName)) {
      return;
    }

    jsonTypesToImport.add(rawName);
    if (!declaredType.getTypeArguments().isEmpty()) {
      unwrapAndCollect(declaredType);
    }
  }

  private boolean isWrapperOrCollection(String rawName) {
    return rawName.startsWith("java.util.List")
        || rawName.startsWith("java.util.Set")
        || rawName.startsWith("java.util.Map")
        || rawName.startsWith("java.util.Optional")
        || "io.kestrel.Response".equals(rawName)
        || "io.kestrel.Page".equals(rawName)
        || "io.kestrel.CursorPage".equals(rawName)
        || "io.kestrel.httpclient.HttpClientResponse".equals(rawName);
  }

  private void unwrapAndCollect(DeclaredType declaredType) {
    for (TypeMirror arg : declaredType.getTypeArguments()) {
      collectJsonTypes(arg);
    }
  }

  private boolean isJdkType(String rawName) {
    return rawName.startsWith("java.") || rawName.startsWith("javax.");
  }

  private boolean isJson(List<AnnotationMirror> annotations) {
    return annotations.stream()
        .anyMatch(ann -> Json.class.getName().equals(ann.getAnnotationType().toString()));
  }

  @Override
  public void generate() throws IOException {}

  @Override
  public void generateInitial() throws IOException {
    Set<String> pending = new TreeSet<>(jsonTypesToImport);
    pending.removeAll(emittedTypes);
    if (pending.isEmpty()) {
      return;
    }
    String className =
        generatedRound == 0 ? "AvajeJsonImports" : "AvajeJsonImports_" + generatedRound;
    String importsList = formatImportsList(pending);

    JavaFile.builder("io.kestrel.generated", createImportsInterface(className, importsList))
        .build()
        .writeTo(requireEnv().getFiler());

    emittedTypes.addAll(pending);
    generatedRound++;
  }

  private static String formatImportsList(Set<String> types) {
    return "{"
        + types.stream().map(type -> type + ".class").collect(Collectors.joining(", "))
        + "}";
  }

  private TypeSpec createImportsInterface(String className, String importsList) {
    return TypeSpec.interfaceBuilder(className)
        .addAnnotation(ElementSupport.generatedAnnotation())
        .addAnnotation(
            AnnotationSpec.builder(ClassName.get("io.avaje.jsonb", "Json", "Import"))
                .addMember("value", "$L", importsList)
                .build())
        .build();
  }
}
