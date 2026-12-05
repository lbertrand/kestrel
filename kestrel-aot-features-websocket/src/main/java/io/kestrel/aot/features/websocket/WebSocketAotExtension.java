package io.kestrel.aot.features.websocket;

import java.io.IOException;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Singleton;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.websocket.OnClose;
import io.kestrel.aot.websocket.OnError;
import io.kestrel.aot.websocket.OnMessage;
import io.kestrel.aot.websocket.OnOpen;
import io.kestrel.aot.websocket.WebSocket;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link KestrelAotExtension} validating {@link WebSocket} endpoints, generating
 * {@code *_WebSocketEndpoint} adapters, and wiring {@code WebSockets.builder()} into {@code
 * *_AotApplication}.
 */
@AutoService(KestrelAotExtension.class)
public class WebSocketAotExtension implements KestrelAotExtension {

  private static final Pattern PARAM_NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
  private static final String JSON_ANN_FQN = "io.kestrel.json.Json";
  private static final String UPGRADE_HANDLER_FQN = "io.kestrel.websocket.WebSocketUpgradeHandler";
  private static final ClassName WEBSOCKETS_CLASS =
      ClassName.get("io.kestrel.websocket", "WebSockets");
  private static final ClassName DURATION_CLASS = ClassName.get(Duration.class);

  private @Nullable ProcessingEnvironment processingEnv;
  private final Set<String> analyzedTypes = new HashSet<>();
  private final Set<String> analyzedLifecycle = new HashSet<>();
  private final Map<String, WebSocketEndpointCodegen.EndpointModel> endpointsByKey =
      new HashMap<>();
  private final Set<TypeElement> generatedOwners = new HashSet<>();
  private boolean hasKestrelApp;
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        WebSocket.class.getName(),
        OnOpen.class.getName(),
        OnMessage.class.getName(),
        OnClose.class.getName(),
        OnError.class.getName(),
        Kestrel.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element el : roundEnv.getElementsAnnotatedWith(Kestrel.class)) {
      if (el.getKind() == ElementKind.CLASS) {
        hasKestrelApp = true;
      }
    }
    for (Element el : roundEnv.getElementsAnnotatedWith(WebSocket.class)) {
      if (el instanceof TypeElement type && analyzedTypes.add(type.getQualifiedName().toString())) {
        analyzeEndpoint(type);
      }
    }
    validateOrphanLifecycle(roundEnv, OnOpen.class);
    validateOrphanLifecycle(roundEnv, OnMessage.class);
    validateOrphanLifecycle(roundEnv, OnClose.class);
    validateOrphanLifecycle(roundEnv, OnError.class);
  }

  @Override
  public void generateInitial() throws IOException {
    if (hasErrors) {
      return;
    }
    for (WebSocketEndpointCodegen.EndpointModel model : endpointsByKey.values()) {
      if (generatedOwners.add(model.owner())) {
        WebSocketEndpointCodegen.generate(requireEnv(), model);
      }
    }
  }

  @Override
  public void generate() {}

  @Override
  public Set<TypeElement> requiredBeans() {
    if (hasErrors || endpointsByKey.isEmpty()) {
      return Set.of();
    }
    Set<TypeElement> required = new LinkedHashSet<>();
    for (WebSocketEndpointCodegen.EndpointModel model : endpointsByKey.values()) {
      required.add(model.owner());
    }
    return required;
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    if (!hasKestrelApp || hasErrors || endpointsByKey.isEmpty()) {
      return List.of();
    }
    List<WebSocketEndpointCodegen.EndpointModel> sorted =
        endpointsByKey.values().stream()
            .sorted(Comparator.comparing(WebSocketEndpointCodegen.EndpointModel::path))
            .toList();

    CodeBlock.Builder call =
        CodeBlock.builder().add("$L.feature($T.builder()\n", builderVar, WEBSOCKETS_CLASS);
    TypeElement handlerType = requireEnv().getElementUtils().getTypeElement(UPGRADE_HANDLER_FQN);
    Optional<CodeBlock> wiredHandler =
        handlerType != null ? wiring.resolveOptional(handlerType) : Optional.empty();
    wiredHandler.ifPresent(handler -> call.add("    .upgradeHandler($L)\n", handler));

    for (WebSocketEndpointCodegen.EndpointModel model : sorted) {
      ClassName adapterClass =
          WebSocketEndpointCodegen.generatedClassName(requireEnv(), model.owner());
      call.add(
          "    .endpoint($S, new $T($L), $L, $T.parse($S))\n",
          model.path(),
          adapterClass,
          wiring.resolve(model.owner()),
          model.maxFrameBytes(),
          DURATION_CLASS,
          model.idleTimeout());
    }
    call.add("    .build());\n");
    return List.of(call.build());
  }

  private void validateOrphanLifecycle(
      RoundEnvironment roundEnv, Class<? extends java.lang.annotation.Annotation> ann) {
    for (Element el : roundEnv.getElementsAnnotatedWith(ann)) {
      if (!(el instanceof ExecutableElement method)) {
        continue;
      }
      if (!(method.getEnclosingElement() instanceof TypeElement owner)) {
        continue;
      }
      String key =
          ann.getSimpleName() + ":" + owner.getQualifiedName() + "#" + method.getSimpleName();
      if (analyzedLifecycle.add(key) && owner.getAnnotation(WebSocket.class) == null) {
        error(method, "@" + ann.getSimpleName() + " must be declared inside a @WebSocket class");
      }
    }
  }

  private void analyzeEndpoint(TypeElement owner) {
    if (owner.getKind() != ElementKind.CLASS || owner.getModifiers().contains(Modifier.ABSTRACT)) {
      error(owner, "@WebSocket must annotate a concrete class");
      return;
    }
    if (owner.getNestingKind().isNested() && !owner.getModifiers().contains(Modifier.STATIC)) {
      error(owner, "Nested @WebSocket class must be static");
      return;
    }
    if (owner.getAnnotation(Singleton.class) == null) {
      error(owner, "@WebSocket class must also be annotated with @Singleton");
      return;
    }
    WebSocket ann = Objects.requireNonNull(owner.getAnnotation(WebSocket.class));
    String normalizedKey = validatePath(owner, ann.value());
    if (normalizedKey == null || !validateLimits(owner, ann)) {
      return;
    }
    if (endpointsByKey.containsKey(normalizedKey)) {
      error(owner, "Duplicate @WebSocket path template: " + ann.value().trim());
      return;
    }
    WebSocketEndpointCodegen.EndpointModel model =
        collectLifecycleMethods(owner, ann, normalizedKey);
    if (model != null) {
      endpointsByKey.put(normalizedKey, model);
    }
  }

  private boolean validateLimits(TypeElement owner, WebSocket ann) {
    boolean ok = true;
    if (ann.maxFrameBytes() <= 0) {
      error(owner, "@WebSocket maxFrameBytes must be > 0");
      ok = false;
    }
    try {
      Duration idle = Duration.parse(ann.idleTimeout().trim());
      if (idle.isZero() || idle.isNegative()) {
        error(owner, "@WebSocket idleTimeout must be positive");
        ok = false;
      }
    } catch (DateTimeParseException ex) {
      error(
          owner, "@WebSocket idleTimeout must be a valid ISO-8601 duration: " + ann.idleTimeout());
      ok = false;
    }
    return ok;
  }

  private @Nullable String validatePath(TypeElement owner, String rawPath) {
    String trimmed = rawPath.trim();
    if (trimmed.isEmpty() || !trimmed.startsWith("/")) {
      error(owner, "@WebSocket path must start with '/': " + rawPath);
      return null;
    }
    if (trimmed.length() > 1 && trimmed.endsWith("/")) {
      trimmed = trimmed.substring(0, trimmed.length() - 1);
    }
    if (trimmed.equals("/")) {
      return "/";
    }
    String[] segments = trimmed.substring(1).split("/", -1);
    Set<String> seenParams = new HashSet<>();
    List<String> normalized = new ArrayList<>(segments.length);
    for (String seg : segments) {
      String part = normalizeSegment(owner, rawPath, seg, seenParams);
      if (part == null) {
        return null;
      }
      normalized.add(part);
    }
    return "/" + String.join("/", normalized);
  }

  private @Nullable String normalizeSegment(
      TypeElement owner, String rawPath, String seg, Set<String> seenParams) {
    if (seg.isEmpty()) {
      error(owner, "@WebSocket path must not contain empty segments: " + rawPath);
      return null;
    }
    if (seg.startsWith("{") && seg.endsWith("}")) {
      String name = seg.substring(1, seg.length() - 1);
      if (!PARAM_NAME.matcher(name).matches() || !seenParams.add(name)) {
        error(owner, "Invalid or duplicate @WebSocket path parameter: " + seg);
        return null;
      }
      return "{*}";
    }
    if (seg.contains("{") || seg.contains("}")) {
      error(owner, "Malformed @WebSocket path segment: " + seg);
      return null;
    }
    return seg;
  }

  private WebSocketEndpointCodegen.@Nullable EndpointModel collectLifecycleMethods(
      TypeElement owner, WebSocket ann, String normalizedKey) {
    LifecycleAccumulator acc = new LifecycleAccumulator();
    for (Element enclosed : owner.getEnclosedElements()) {
      if (enclosed instanceof ExecutableElement method && !collectMethod(method, acc)) {
        acc.valid = false;
      }
    }
    if (!acc.valid) {
      return null;
    }
    String trimmed = ann.value().trim();
    String cleanPath =
        trimmed.length() > 1 && trimmed.endsWith("/")
            ? trimmed.substring(0, trimmed.length() - 1)
            : trimmed;
    return new WebSocketEndpointCodegen.EndpointModel(
        owner,
        cleanPath,
        normalizedKey,
        ann.maxFrameBytes(),
        ann.idleTimeout().trim(),
        acc.onOpen,
        acc.onText,
        acc.jsonPayloadType,
        acc.onBinary,
        acc.onClose,
        acc.onError);
  }

  private boolean collectMethod(ExecutableElement method, LifecycleAccumulator acc) {
    boolean ok = true;
    if (method.getAnnotation(OnOpen.class) != null) {
      ok &= recordOpen(method, acc);
    }
    if (method.getAnnotation(OnClose.class) != null) {
      ok &= recordClose(method, acc);
    }
    if (method.getAnnotation(OnError.class) != null) {
      ok &= recordError(method, acc);
    }
    if (method.getAnnotation(OnMessage.class) != null) {
      ok &= recordMessage(method, acc);
    }
    return ok;
  }

  private boolean recordOpen(ExecutableElement method, LifecycleAccumulator acc) {
    if (!validateLifecycleMethod(method, OnOpen.class, Set.of())) {
      return false;
    }
    if (acc.onOpen != null) {
      error(method, "Duplicate @OnOpen method in @WebSocket class");
      return false;
    }
    acc.onOpen = method;
    return true;
  }

  private boolean recordClose(ExecutableElement method, LifecycleAccumulator acc) {
    if (!validateLifecycleMethod(
        method, OnClose.class, Set.of(WebSocketEndpointCodegen.CLOSE_REASON_FQN))) {
      return false;
    }
    if (acc.onClose != null) {
      error(method, "Duplicate @OnClose method in @WebSocket class");
      return false;
    }
    acc.onClose = method;
    return true;
  }

  private boolean recordError(ExecutableElement method, LifecycleAccumulator acc) {
    if (!validateLifecycleMethod(method, OnError.class, Set.of(Throwable.class.getName()))) {
      return false;
    }
    if (acc.onError != null) {
      error(method, "Duplicate @OnError method in @WebSocket class");
      return false;
    }
    acc.onError = method;
    return true;
  }

  private boolean recordMessage(ExecutableElement method, LifecycleAccumulator acc) {
    MessageKind kind = classifyOnMessage(method);
    if (kind == null) {
      return false;
    }
    if (kind.isBinary()) {
      if (acc.onBinary != null) {
        error(method, "Duplicate binary @OnMessage method in @WebSocket class");
        return false;
      }
      acc.onBinary = method;
      return true;
    }
    if (acc.onText != null) {
      error(method, "Duplicate text @OnMessage method in @WebSocket class");
      return false;
    }
    acc.onText = method;
    acc.jsonPayloadType = kind.jsonType();
    return true;
  }

  private static final class LifecycleAccumulator {
    @Nullable ExecutableElement onOpen;
    @Nullable ExecutableElement onText;
    @Nullable TypeMirror jsonPayloadType;
    @Nullable ExecutableElement onBinary;
    @Nullable ExecutableElement onClose;
    @Nullable ExecutableElement onError;
    boolean valid = true;
  }

  private boolean validateLifecycleMethod(
      ExecutableElement method,
      Class<? extends java.lang.annotation.Annotation> ann,
      Set<String> allowedExtraTypes) {
    if (!validateCommonSignature(method, ann.getSimpleName())) {
      return false;
    }
    boolean seenSession = false;
    boolean seenExtra = false;
    for (VariableElement param : method.getParameters()) {
      String typeName = param.asType().toString();
      if (WebSocketEndpointCodegen.SESSION_FQN.equals(typeName) && !seenSession) {
        seenSession = true;
      } else if (allowedExtraTypes.contains(typeName) && !seenExtra) {
        seenExtra = true;
      } else {
        error(
            param,
            "Unsupported parameter type '" + typeName + "' on @" + ann.getSimpleName() + " method");
        return false;
      }
    }
    return true;
  }

  private @Nullable MessageKind classifyOnMessage(ExecutableElement method) {
    if (!validateCommonSignature(method, "OnMessage")) {
      return null;
    }
    boolean seenSession = false;
    VariableElement payloadParam = null;
    for (VariableElement param : method.getParameters()) {
      if (WebSocketEndpointCodegen.SESSION_FQN.equals(param.asType().toString()) && !seenSession) {
        seenSession = true;
      } else if (payloadParam == null) {
        payloadParam = param;
      } else {
        error(
            param,
            "@OnMessage accepts at most one payload parameter and optional WebSocketSession");
        return null;
      }
    }
    if (payloadParam == null) {
      error(method, "@OnMessage must declare a String, byte[], or @Json payload parameter");
      return null;
    }
    String payloadType = payloadParam.asType().toString();
    if ("byte[]".equals(payloadType)) {
      return new MessageKind(true, null);
    }
    if (String.class.getName().equals(payloadType)) {
      return new MessageKind(false, null);
    }
    if (isJsonAnnotated(payloadParam.asType())) {
      return new MessageKind(false, payloadParam.asType());
    }
    error(
        payloadParam,
        "@OnMessage payload must be String, byte[], or @Json-annotated type, got: " + payloadType);
    return null;
  }

  private boolean validateCommonSignature(ExecutableElement method, String annName) {
    if (method.getModifiers().contains(Modifier.PRIVATE)
        || method.getModifiers().contains(Modifier.STATIC)) {
      error(method, "@" + annName + " method must not be private or static");
      return false;
    }
    if (method.getReturnType().getKind() != TypeKind.VOID) {
      error(method, "@" + annName + " method must return void");
      return false;
    }
    return true;
  }

  private static boolean isJsonAnnotated(TypeMirror mirror) {
    if (!(mirror instanceof DeclaredType dt) || !(dt.asElement() instanceof TypeElement te)) {
      return false;
    }
    for (AnnotationMirror am : te.getAnnotationMirrors()) {
      if (am.getAnnotationType().asElement() instanceof TypeElement annEl
          && JSON_ANN_FQN.equals(annEl.getQualifiedName().toString())) {
        return true;
      }
    }
    return false;
  }

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  private void error(Element element, String message) {
    hasErrors = true;
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  private record MessageKind(boolean isBinary, @Nullable TypeMirror jsonType) {}
}
