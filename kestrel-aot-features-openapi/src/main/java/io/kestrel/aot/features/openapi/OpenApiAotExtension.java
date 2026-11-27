package io.kestrel.aot.features.openapi;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.StandardLocation;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.aot.openapi.ApiResponse;
import io.kestrel.aot.openapi.ApiResponses;
import io.kestrel.aot.openapi.OpenApi;
import io.kestrel.aot.openapi.OpenApiUiMode;
import io.kestrel.aot.openapi.Operation;
import io.kestrel.aot.openapi.Schema;
import io.kestrel.aot.openapi.Tag;
import io.kestrel.openapi.OpenApiDocument;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * AOT extension that validates {@link OpenApi} declarations on {@code @Kestrel} classes, generates
 * deterministic {@code META-INF/kestrel/openapi.json} and {@code META-INF/kestrel/openapi.yaml}
 * resources at build time, and contributes direct {@code io.kestrel.openapi.OpenApi} route wiring.
 */
@AutoService(KestrelAotExtension.class)
public class OpenApiAotExtension implements KestrelAotExtension {

  static final String JSON_RESOURCE = "META-INF/kestrel/openapi.json";
  static final String YAML_RESOURCE = "META-INF/kestrel/openapi.yaml";

  private static final String HTTP_CLIENT_ANN = "io.kestrel.aot.httpclient.HttpClient";
  private static final ClassName RUNTIME_OPENAPI = ClassName.get("io.kestrel.openapi", "OpenApi");
  private static final ClassName RUNTIME_UI = ClassName.get("io.kestrel.openapi", "OpenApiUi");

  private @Nullable ProcessingEnvironment processingEnv;
  private @Nullable OpenApiSpec openApiSpec;
  private boolean hasErrors;
  private final Map<String, TypeElement> controllersByFqn = new LinkedHashMap<>();

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        OpenApi.class.getName(),
        Operation.class.getName(),
        ApiResponse.class.getName(),
        ApiResponses.class.getName(),
        Tag.class.getName(),
        Schema.class.getName(),
        Path.class.getName(),
        Get.class.getName(),
        Post.class.getName(),
        Put.class.getName(),
        Delete.class.getName(),
        Patch.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    collectOpenApiSpecs(roundEnv);
    collectRouteControllers(roundEnv);
  }

  @Override
  public void generate() throws IOException {
    if (openApiSpec == null || hasErrors) {
      return;
    }
    List<TypeElement> sortedControllers = new ArrayList<>(controllersByFqn.values());
    sortedControllers.sort(Comparator.comparing(c -> c.getQualifiedName().toString()));
    OpenApiDocument document =
        new OpenApiRouteAnalyzer(requireEnv()).analyze(openApiSpec, sortedControllers);
    writeResource(JSON_RESOURCE, document.toJson());
    writeResource(YAML_RESOURCE, document.toYaml());
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar) {
    if (openApiSpec == null || hasErrors) {
      return List.of();
    }
    CodeBlock.Builder stmt =
        CodeBlock.builder()
            .add(
                "$L.routes($T.fromClasspath($S, $S, $S)",
                builderVar,
                RUNTIME_OPENAPI,
                JSON_RESOURCE,
                YAML_RESOURCE,
                openApiSpec.title());
    if (!"/openapi.json".equals(openApiSpec.jsonPath())) {
      stmt.add(".jsonPath($S)", openApiSpec.jsonPath());
    }
    if (!"/openapi.yaml".equals(openApiSpec.yamlPath())) {
      stmt.add(".yamlPath($S)", openApiSpec.yamlPath());
    }
    if (openApiSpec.ui() != OpenApiUiMode.NONE) {
      stmt.add(".ui($T.$L)", RUNTIME_UI, openApiSpec.ui().name());
      if (!"/openapi".equals(openApiSpec.uiPath())) {
        stmt.add(".uiPath($S)", openApiSpec.uiPath());
      }
    }
    stmt.add(");\n");
    return List.of(stmt.build());
  }

  private void collectOpenApiSpecs(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(OpenApi.class)) {
      if (element instanceof TypeElement typeElement) {
        analyzeOpenApiType(typeElement);
      }
    }
  }

  private void analyzeOpenApiType(TypeElement typeElement) {
    if (typeElement.getAnnotation(Kestrel.class) == null) {
      error("@OpenApi must be declared on a class annotated with @Kestrel", typeElement);
      return;
    }
    if (openApiSpec != null) {
      error("Duplicate @OpenApi declaration on " + typeElement.getQualifiedName(), typeElement);
      return;
    }
    OpenApi ann = typeElement.getAnnotation(OpenApi.class);
    if (ann.title().isBlank() || ann.version().isBlank()) {
      error(
          ann.title().isBlank()
              ? "@OpenApi title must not be blank"
              : "@OpenApi version must not be blank",
          typeElement);
      return;
    }
    buildSpecIfValid(ann, typeElement);
  }

  private void buildSpecIfValid(OpenApi ann, TypeElement typeElement) {
    String jsonPath = validateRoutePath("@OpenApi jsonPath", ann.jsonPath(), typeElement);
    String yamlPath = validateRoutePath("@OpenApi yamlPath", ann.yamlPath(), typeElement);
    String uiPath = validateRoutePath("@OpenApi uiPath", ann.uiPath(), typeElement);
    if (jsonPath == null || yamlPath == null || uiPath == null) {
      return;
    }
    if (jsonPath.equals(yamlPath)) {
      error("@OpenApi jsonPath and yamlPath must be distinct: " + jsonPath, typeElement);
      return;
    }
    if (ann.ui() != OpenApiUiMode.NONE && (uiPath.equals(jsonPath) || uiPath.equals(yamlPath))) {
      error("@OpenApi uiPath must be distinct from jsonPath and yamlPath: " + uiPath, typeElement);
      return;
    }
    List<String> servers = normalizeServers(ann.servers(), typeElement);
    if (servers != null) {
      this.openApiSpec =
          new OpenApiSpec(
              ann.title().trim(),
              ann.version().trim(),
              ann.description().trim(),
              servers,
              jsonPath,
              yamlPath,
              ann.ui(),
              uiPath);
    }
  }

  private @Nullable String validateRoutePath(String name, String value, Element target) {
    String trimmed = value.trim();
    if (trimmed.isEmpty() || !trimmed.startsWith("/")) {
      error(name + " must start with '/': " + value, target);
      return null;
    }
    return trimmed;
  }

  private @Nullable List<String> normalizeServers(String[] rawServers, Element target) {
    List<String> servers = new ArrayList<>(rawServers.length);
    for (String server : rawServers) {
      if (server == null || server.isBlank()) {
        error("@OpenApi servers must not contain blank entries", target);
        return null;
      }
      servers.add(server.trim());
    }
    return List.copyOf(servers);
  }

  private void collectRouteControllers(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(Path.class)) {
      if (element instanceof TypeElement typeElement) {
        registerController(typeElement);
      }
    }
    for (Class<? extends java.lang.annotation.Annotation> verb :
        List.of(Get.class, Post.class, Put.class, Delete.class, Patch.class)) {
      for (Element element : roundEnv.getElementsAnnotatedWith(verb)) {
        if (element.getEnclosingElement() instanceof TypeElement controller) {
          registerController(controller);
        }
      }
    }
  }

  private void registerController(TypeElement controller) {
    if (controller.getKind() != ElementKind.CLASS
        || hasAnnotationFqn(controller, HTTP_CLIENT_ANN)) {
      return;
    }
    controllersByFqn.putIfAbsent(controller.getQualifiedName().toString(), controller);
  }

  private static boolean hasAnnotationFqn(Element element, String fqn) {
    for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
      if (mirror.getAnnotationType().asElement() instanceof TypeElement annType
          && annType.getQualifiedName().toString().equals(fqn)) {
        return true;
      }
    }
    return false;
  }

  private void writeResource(String path, String content) throws IOException {
    FileObject fileObject =
        requireEnv().getFiler().createResource(StandardLocation.CLASS_OUTPUT, "", path);
    try (Writer writer = fileObject.openWriter()) {
      writer.write(content);
    }
  }

  private void error(String message, Element element) {
    hasErrors = true;
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv);
  }

  record OpenApiSpec(
      String title,
      String version,
      String description,
      List<String> servers,
      String jsonPath,
      String yamlPath,
      OpenApiUiMode ui,
      String uiPath) {}
}
