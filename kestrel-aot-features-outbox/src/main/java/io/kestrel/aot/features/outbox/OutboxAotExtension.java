package io.kestrel.aot.features.outbox;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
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
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Bean;
import io.kestrel.aot.annotations.Factory;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Singleton;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.outbox.OutboxHandler;
import io.kestrel.aot.outbox.OutboxRelay;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterSpec;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link KestrelAotExtension} validating {@link OutboxRelay} and {@link OutboxHandler}
 * declarations, generating a {@code @Factory} for {@code Outbox}, and wiring a zero-reflection Java
 * 25 {@code switch} {@code OutboxDispatcher} + {@code OutboxRelay} into {@code *_AotApplication}.
 */
@AutoService(KestrelAotExtension.class)
public class OutboxAotExtension implements KestrelAotExtension {

  private static final String DATABASE_FQN = "io.kestrel.jdbc.Database";
  private static final String OUTBOX_EVENT_FQN = "io.kestrel.outbox.OutboxEvent";
  private static final String JSON_ANN_FQN = "io.kestrel.json.Json";
  private static final String JSON_CODEC_FQN = "io.kestrel.media.json.JsonCodec";
  private static final String GENERATED_DEFAULT_PACKAGE = "io.kestrel.generated";
  private static final Pattern VALID_TABLE = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

  private static final ClassName OUTBOX_CLASS = ClassName.get("io.kestrel.outbox", "Outbox");
  private static final ClassName OUTBOX_RELAY_CLASS =
      ClassName.get("io.kestrel.outbox", "OutboxRelay");
  private static final ClassName OUTBOX_DISPATCHER_CLASS =
      ClassName.get("io.kestrel.outbox", "OutboxDispatcher");
  private static final ClassName DATABASE_CLASS = ClassName.get("io.kestrel.jdbc", "Database");
  private static final ClassName JSON_CODEC_CLASS =
      ClassName.get("io.kestrel.media.json", "JsonCodec");
  private static final ClassName DURATION_CLASS = ClassName.get(Duration.class);
  private static final ClassName BYTE_ARRAY_INPUT_STREAM =
      ClassName.get(ByteArrayInputStream.class);
  private static final ClassName STANDARD_CHARSETS = ClassName.get(StandardCharsets.class);

  private @Nullable ProcessingEnvironment processingEnv;
  private final Set<String> analyzedRelays = new HashSet<>();
  private final Set<String> analyzedHandlers = new HashSet<>();
  private final Set<String> seenEventTypes = new HashSet<>();
  private final List<HandlerSpec> handlerSpecs = new ArrayList<>();
  private @Nullable RelaySpec relaySpec;
  private boolean factoryGenerated;
  private boolean hasKestrelApp;
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        OutboxRelay.class.getName(), OutboxHandler.class.getName(), Kestrel.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element el : roundEnv.getElementsAnnotatedWith(Kestrel.class)) {
      if (el.getKind() == ElementKind.CLASS) {
        hasKestrelApp = true;
      }
    }
    for (Element el : roundEnv.getElementsAnnotatedWith(OutboxRelay.class)) {
      if (el instanceof TypeElement owner
          && analyzedRelays.add(owner.getQualifiedName().toString())) {
        analyzeRelay(owner);
      }
    }
    for (Element el : roundEnv.getElementsAnnotatedWith(OutboxHandler.class)) {
      if (el instanceof ExecutableElement method) {
        analyzeHandler(method);
      }
    }
  }

  @Override
  public void generateInitial() throws IOException {
    if (hasErrors || relaySpec == null || factoryGenerated) {
      return;
    }
    factoryGenerated = true;
    writeOutboxFactory(relaySpec);
  }

  @Override
  public void generate() {}

  @Override
  public Set<TypeElement> requiredBeans() {
    if (hasErrors || handlerSpecs.isEmpty()) {
      return Set.of();
    }
    Set<TypeElement> required = new LinkedHashSet<>();
    for (HandlerSpec spec : handlerSpecs) {
      required.add(spec.owner());
    }
    return required;
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    if (!hasKestrelApp || hasErrors || (relaySpec == null && handlerSpecs.isEmpty())) {
      return List.of();
    }
    TypeElement dbType = requireEnv().getElementUtils().getTypeElement(DATABASE_FQN);
    Optional<CodeBlock> wiredDb =
        dbType != null ? wiring.resolveOptional(dbType) : Optional.empty();
    if (wiredDb.isEmpty()) {
      Element anchor = relaySpec != null ? relaySpec.owner() : handlerSpecs.getFirst().method();
      error(anchor, "@OutboxRelay/@OutboxHandler requires a Database @Bean in the application");
      return List.of();
    }

    List<CodeBlock> blocks = new ArrayList<>();
    List<HandlerSpec> sorted =
        handlerSpecs.stream().sorted(Comparator.comparing(HandlerSpec::eventType)).toList();
    List<Integer> codecIndices = emitCodecs(sorted, blocks);
    blocks.add(emitDispatcherBlock(sorted, codecIndices, wiring));

    RelaySpec effective =
        relaySpec != null
            ? relaySpec
            : new RelaySpec(handlerSpecs.getFirst().owner(), "PT1S", 50, 10, "kestrel_outbox");
    blocks.add(
        CodeBlock.of(
            "$L.addComponent($T.builder($L, kestrelOutboxDispatcher).tableName($S)"
                + ".pollInterval($T.parse($S)).batchSize($L).maxAttempts($L).build());\n",
            builderVar,
            OUTBOX_RELAY_CLASS,
            wiredDb.get(),
            effective.tableName(),
            DURATION_CLASS,
            effective.pollInterval(),
            effective.batchSize(),
            effective.maxAttempts()));
    return blocks;
  }

  private static List<Integer> emitCodecs(List<HandlerSpec> sorted, List<CodeBlock> blocks) {
    int codecIndex = 0;
    List<Integer> codecIndices = new ArrayList<>(sorted.size());
    for (HandlerSpec spec : sorted) {
      if (spec.jsonPayload()) {
        int idx = codecIndex++;
        codecIndices.add(idx);
        blocks.add(
            CodeBlock.of(
                "var outboxCodec$L = $T.of($T.class);\n",
                idx,
                JSON_CODEC_CLASS,
                TypeName.get(spec.paramType())));
      } else {
        codecIndices.add(-1);
      }
    }
    return codecIndices;
  }

  private static CodeBlock emitDispatcherBlock(
      List<HandlerSpec> sorted, List<Integer> codecIndices, BeanWiringContext wiring) {
    CodeBlock.Builder dispatcher = CodeBlock.builder();
    dispatcher.add("$T kestrelOutboxDispatcher = event -> {\n", OUTBOX_DISPATCHER_CLASS);
    dispatcher.indent();
    if (!sorted.isEmpty()) {
      dispatcher.add("switch (event.eventType()) {\n");
      dispatcher.indent();
      for (int i = 0; i < sorted.size(); i++) {
        HandlerSpec spec = sorted.get(i);
        CodeBlock ownerExpr = wiring.resolve(spec.owner());
        int idx = codecIndices.get(i);
        if (idx >= 0) {
          dispatcher.add(
              "case $S -> $L.$L(outboxCodec$L.read(new $T(event.payload().getBytes($T.UTF_8))));\n",
              spec.eventType(),
              ownerExpr,
              spec.method().getSimpleName(),
              idx,
              BYTE_ARRAY_INPUT_STREAM,
              STANDARD_CHARSETS);
        } else {
          dispatcher.add(
              "case $S -> $L.$L(event);\n",
              spec.eventType(),
              ownerExpr,
              spec.method().getSimpleName());
        }
      }
      dispatcher.add("default -> {}\n");
      dispatcher.unindent();
      dispatcher.add("}\n");
    }
    dispatcher.unindent();
    dispatcher.add("};\n");
    return dispatcher.build();
  }

  private void analyzeRelay(TypeElement owner) {
    if (!isKestrelOrFactory(owner)) {
      error(owner, "@OutboxRelay must be declared on a @Kestrel or @Factory class");
      return;
    }
    if (relaySpec != null) {
      error(owner, "Duplicate @OutboxRelay declaration; at most one @OutboxRelay is supported");
      return;
    }
    OutboxRelay ann = Objects.requireNonNull(owner.getAnnotation(OutboxRelay.class));
    if (validateRelayAttributes(owner, ann)) {
      relaySpec =
          new RelaySpec(
              owner,
              ann.pollInterval().trim(),
              ann.batchSize(),
              ann.maxAttempts(),
              ann.tableName().trim());
    }
  }

  private static boolean isKestrelOrFactory(TypeElement owner) {
    return owner.getKind() == ElementKind.CLASS
        && (owner.getAnnotation(Kestrel.class) != null
            || owner.getAnnotation(Factory.class) != null);
  }

  private boolean validateRelayAttributes(TypeElement owner, OutboxRelay ann) {
    boolean valid = true;
    if (!isPositiveDuration(ann.pollInterval().trim())) {
      error(
          owner,
          "@OutboxRelay pollInterval must be a positive ISO-8601 duration (>= 1ms), got '"
              + ann.pollInterval()
              + "'");
      valid = false;
    }
    if (ann.batchSize() <= 0) {
      error(owner, "@OutboxRelay batchSize must be > 0");
      valid = false;
    }
    if (ann.maxAttempts() <= 0) {
      error(owner, "@OutboxRelay maxAttempts must be > 0");
      valid = false;
    }
    String table = ann.tableName().trim();
    if (table.isEmpty() || !VALID_TABLE.matcher(table).matches()) {
      error(owner, "@OutboxRelay tableName must match [A-Za-z_][A-Za-z0-9_]*");
      valid = false;
    }
    return valid;
  }

  private void analyzeHandler(ExecutableElement method) {
    if (!(method.getEnclosingElement() instanceof TypeElement owner)) {
      return;
    }
    String key = owner.getQualifiedName() + "#" + method.getSimpleName();
    if (!analyzedHandlers.add(key) || !validateHandlerModifiers(method, owner)) {
      return;
    }
    OutboxHandler ann = Objects.requireNonNull(method.getAnnotation(OutboxHandler.class));
    String eventType = ann.eventType().trim();
    if (eventType.isEmpty()) {
      error(method, "@OutboxHandler eventType must not be blank");
      return;
    }
    if (!seenEventTypes.add(eventType)) {
      error(method, "Duplicate @OutboxHandler eventType '" + eventType + "'");
      return;
    }
    registerHandlerParam(owner, method, eventType);
  }

  private boolean validateHandlerModifiers(ExecutableElement method, TypeElement owner) {
    if (owner.getAnnotation(Singleton.class) == null) {
      error(method, "@OutboxHandler method must be declared inside a @Singleton bean");
      return false;
    }
    if (method.getModifiers().contains(Modifier.PRIVATE)
        || method.getModifiers().contains(Modifier.STATIC)) {
      error(method, "@OutboxHandler method must not be private or static");
      return false;
    }
    return true;
  }

  private void registerHandlerParam(TypeElement owner, ExecutableElement method, String eventType) {
    List<? extends VariableElement> params = method.getParameters();
    if (params.size() != 1) {
      error(method, "@OutboxHandler method must accept exactly 1 parameter");
      return;
    }
    TypeMirror paramType = params.getFirst().asType();
    if (OUTBOX_EVENT_FQN.equals(paramType.toString())) {
      handlerSpecs.add(new HandlerSpec(owner, method, eventType, paramType, false));
      return;
    }
    if (!isJsonAnnotated(paramType)) {
      error(
          method, "@OutboxHandler parameter must be OutboxEvent or a @Json-annotated record/class");
      return;
    }
    if (requireEnv().getElementUtils().getTypeElement(JSON_CODEC_FQN) == null) {
      error(method, "@OutboxHandler with @Json payload requires kestrel-media-json on classpath");
      return;
    }
    handlerSpecs.add(new HandlerSpec(owner, method, eventType, paramType, true));
  }

  private void writeOutboxFactory(RelaySpec spec) throws IOException {
    String pkg =
        requireEnv().getElementUtils().getPackageOf(spec.owner()).getQualifiedName().toString();
    if (pkg.isEmpty()) {
      pkg = GENERATED_DEFAULT_PACKAGE;
    }
    String factoryName = spec.owner().getSimpleName() + "_OutboxFactory";
    MethodSpec beanMethod =
        MethodSpec.methodBuilder("outbox")
            .addAnnotation(Bean.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(OUTBOX_CLASS)
            .addParameter(ParameterSpec.builder(DATABASE_CLASS, "database").build())
            .addStatement(
                "return $T.builder(database).tableName($S).build()", OUTBOX_CLASS, spec.tableName())
            .build();
    TypeSpec factoryType =
        TypeSpec.classBuilder(factoryName)
            .addAnnotation(Factory.class)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(beanMethod)
            .build();
    JavaFile.builder(pkg, factoryType).build().writeTo(requireEnv().getFiler());
  }

  private boolean isJsonAnnotated(TypeMirror type) {
    if (!(type instanceof DeclaredType declared)
        || !(declared.asElement() instanceof TypeElement typeEl)) {
      return false;
    }
    for (AnnotationMirror mirror : typeEl.getAnnotationMirrors()) {
      if (mirror.getAnnotationType().asElement() instanceof TypeElement annEl
          && JSON_ANN_FQN.equals(annEl.getQualifiedName().toString())) {
        return true;
      }
    }
    return false;
  }

  private static boolean isPositiveDuration(String raw) {
    if (raw.isEmpty()) {
      return false;
    }
    try {
      Duration d = Duration.parse(raw);
      return !d.isZero() && !d.isNegative() && d.toMillis() >= 1L;
    } catch (DateTimeParseException ignored) {
      return false;
    }
  }

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  private void error(Element el, String message) {
    hasErrors = true;
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, el);
  }

  private record RelaySpec(
      TypeElement owner, String pollInterval, int batchSize, int maxAttempts, String tableName) {}

  private record HandlerSpec(
      TypeElement owner,
      ExecutableElement method,
      String eventType,
      TypeMirror paramType,
      boolean jsonPayload) {}
}
