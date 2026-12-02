package io.kestrel.aot.features.httpclient;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Bulkhead;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.aot.api.MediaGenerator;
import io.kestrel.aot.features.httpclient.HttpClientResilienceValidator.BreakerSpec;
import io.kestrel.aot.features.httpclient.HttpClientResilienceValidator.BulkheadSpec;
import io.kestrel.aot.features.httpclient.HttpClientResilienceValidator.RetrySpec;
import io.kestrel.aot.httpclient.CircuitBreaker;
import io.kestrel.aot.httpclient.HttpClient;
import io.kestrel.aot.httpclient.Retry;
import io.kestrel.aot.httpclient.Timeout;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.JavaFile;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time AOT extension generating {@code *_HttpClientImpl} {@code @Singleton} beans for
 * {@link HttpClient}-annotated interfaces.
 */
@AutoService(KestrelAotExtension.class)
public class HttpClientAotExtension implements KestrelAotExtension {

  private static final Pattern PATH_PLACEHOLDER = Pattern.compile("\\{([^}]+)\\}");

  private @Nullable ProcessingEnvironment processingEnv;
  private final Map<String, ClientSpec> pendingClients = new LinkedHashMap<>();
  private final Set<String> generatedClients = new HashSet<>();
  private @Nullable List<MediaGenerator> mediaGenerators;

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  private List<MediaGenerator> requireMediaGenerators() {
    return Objects.requireNonNull(mediaGenerators, "MediaGenerators not initialized");
  }

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
    this.mediaGenerators = new ArrayList<>();
    for (MediaGenerator generator :
        ServiceLoader.load(MediaGenerator.class, getClass().getClassLoader())) {
      generator.init(processingEnv);
      mediaGenerators.add(generator);
    }
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        HttpClient.class.getName(),
        Retry.class.getName(),
        CircuitBreaker.class.getName(),
        Timeout.class.getName(),
        Bulkhead.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(HttpClient.class)) {
      if (!(element instanceof TypeElement typeElement)) {
        continue;
      }
      String fqcn = typeElement.getQualifiedName().toString();
      if (generatedClients.contains(fqcn) || pendingClients.containsKey(fqcn)) {
        continue;
      }
      analyzeClientInterface(typeElement, fqcn);
    }
  }

  @Override
  public void generateInitial() throws IOException {
    if (pendingClients.isEmpty()) {
      return;
    }
    HttpClientClassGenerator generator =
        new HttpClientClassGenerator(requireMediaGenerators(), requireEnv());
    for (Map.Entry<String, ClientSpec> entry : pendingClients.entrySet()) {
      String fqcn = entry.getKey();
      if (generatedClients.add(fqcn)) {
        ClientSpec spec = entry.getValue();
        JavaFile file = generator.generate(spec);
        file.writeTo(requireEnv().getFiler());
      }
    }
    pendingClients.clear();
  }

  @Override
  public void generate() {}

  private void analyzeClientInterface(TypeElement typeElement, String fqcn) {
    if (typeElement.getKind() != ElementKind.INTERFACE) {
      error(typeElement, "@HttpClient can only be applied to interfaces: " + fqcn);
      return;
    }
    HttpClient ann = typeElement.getAnnotation(HttpClient.class);
    String baseUrl = ann.baseUrl().trim();
    String configPrefix = ann.configPrefix().trim();
    if (baseUrl.isEmpty() == configPrefix.isEmpty()) {
      error(
          typeElement,
          "@HttpClient must specify either baseUrl or configPrefix (not both or neither): " + fqcn);
      return;
    }

    boolean[] hadResilienceError = new boolean[1];
    RetrySpec classRetry =
        HttpClientResilienceValidator.parseRetry(
            typeElement.getAnnotation(Retry.class), typeElement, requireEnv(), hadResilienceError);
    BreakerSpec breaker =
        HttpClientResilienceValidator.parseCircuitBreaker(
            typeElement.getAnnotation(CircuitBreaker.class),
            typeElement.getSimpleName().toString(),
            typeElement,
            requireEnv(),
            hadResilienceError);
    BulkheadSpec classBulkhead =
        HttpClientResilienceValidator.parseBulkhead(
            typeElement.getAnnotation(Bulkhead.class),
            typeElement.getSimpleName().toString(),
            typeElement,
            requireEnv(),
            hadResilienceError);
    java.time.Duration classTimeout =
        HttpClientResilienceValidator.parseTimeout(
            typeElement.getAnnotation(Timeout.class),
            typeElement,
            requireEnv(),
            hadResilienceError);

    List<MethodSpec> methods = collectMethods(typeElement, hadResilienceError);
    if (methods == null || hadResilienceError[0]) {
      return;
    }
    pendingClients.put(
        fqcn,
        new ClientSpec(
            typeElement,
            baseUrl,
            configPrefix,
            classRetry,
            breaker,
            classBulkhead,
            classTimeout,
            methods));
  }

  private @Nullable List<MethodSpec> collectMethods(
      TypeElement typeElement, boolean[] hadResilienceError) {
    List<MethodSpec> methods = new ArrayList<>();
    for (Element enclosed : typeElement.getEnclosedElements()) {
      if (!(enclosed instanceof ExecutableElement exec)) {
        continue;
      }
      if (exec.isDefault() || exec.getModifiers().contains(Modifier.STATIC)) {
        continue;
      }
      VerbInfo verb = resolveVerb(exec);
      if (verb == null) {
        return null;
      }
      if (!validatePathParams(verb.path(), exec)) {
        return null;
      }
      RetrySpec methodRetry =
          HttpClientResilienceValidator.parseRetry(
              exec.getAnnotation(Retry.class), exec, requireEnv(), hadResilienceError);
      BulkheadSpec methodBulkhead =
          HttpClientResilienceValidator.parseBulkhead(
              exec.getAnnotation(Bulkhead.class),
              typeElement.getSimpleName() + "." + exec.getSimpleName(),
              exec,
              requireEnv(),
              hadResilienceError);
      java.time.Duration methodTimeout =
          HttpClientResilienceValidator.parseTimeout(
              exec.getAnnotation(Timeout.class), exec, requireEnv(), hadResilienceError);
      methods.add(
          new MethodSpec(
              exec, verb.verb(), verb.path(), methodRetry, methodBulkhead, methodTimeout));
    }
    return methods;
  }

  private @Nullable VerbInfo resolveVerb(ExecutableElement method) {
    List<VerbInfo> found = new ArrayList<>();
    addVerbIfPresent(method, Get.class, "get", found);
    addVerbIfPresent(method, Post.class, "post", found);
    addVerbIfPresent(method, Put.class, "put", found);
    addVerbIfPresent(method, Delete.class, "delete", found);
    addVerbIfPresent(method, Patch.class, "patch", found);
    if (found.size() != 1) {
      error(
          method,
          "@HttpClient method must have exactly one HTTP verb annotation (@Get/@Post/@Put/@Delete/@Patch): "
              + method.getSimpleName());
      return null;
    }
    return found.getFirst();
  }

  private void addVerbIfPresent(
      ExecutableElement method,
      Class<? extends Annotation> annoClass,
      String verb,
      List<VerbInfo> found) {
    Annotation ann = method.getAnnotation(annoClass);
    if (ann == null) {
      return;
    }
    String path =
        switch (ann) {
          case Get g -> g.value();
          case Post p -> p.value();
          case Put p -> p.value();
          case Delete d -> d.value();
          case Patch p -> p.value();
          default -> "/";
        };
    found.add(new VerbInfo(verb, path));
  }

  private boolean validatePathParams(String path, ExecutableElement method) {
    Set<String> placeholders = new HashSet<>();
    Matcher matcher = PATH_PLACEHOLDER.matcher(path);
    while (matcher.find()) {
      placeholders.add(matcher.group(1));
    }
    Set<String> annotated =
        method.getParameters().stream()
            .filter(p -> p.getAnnotation(PathParam.class) != null)
            .map(p -> p.getAnnotation(PathParam.class).value())
            .collect(Collectors.toSet());
    if (!placeholders.equals(annotated)) {
      error(
          method, "Path placeholder mismatch in @HttpClient: " + placeholders + " vs " + annotated);
      return false;
    }
    return true;
  }

  private void error(Element element, String message) {
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  private record VerbInfo(String verb, String path) {}

  record MethodSpec(
      ExecutableElement element,
      String verb,
      String path,
      @Nullable RetrySpec retry,
      @Nullable BulkheadSpec bulkhead,
      java.time.@Nullable Duration timeout) {}

  record ClientSpec(
      TypeElement interfaceType,
      String baseUrl,
      String configPrefix,
      @Nullable RetrySpec retry,
      @Nullable BreakerSpec circuitBreaker,
      @Nullable BulkheadSpec bulkhead,
      java.time.@Nullable Duration timeout,
      List<MethodSpec> methods) {}
}
