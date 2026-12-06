package io.kestrel.aot.features.messaging;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Singleton;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.messaging.MessageListener;
import io.kestrel.aot.support.AbstractKestrelAotExtension;
import io.kestrel.aot.support.ElementSupport;
import io.kestrel.aot.support.MediaSupport;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link KestrelAotExtension} validating {@link MessageListener} methods and wiring
 * zero-reflection {@code JsonCodec<T>} decoders and {@code KafkaMessageConsumer} / {@code
 * InMemoryMessageBus} subscriptions into {@code *_AotApplication}.
 */
@AutoService(KestrelAotExtension.class)
public class MessagingAotExtension extends AbstractKestrelAotExtension {

  private static final String MESSAGE_FQN = "io.kestrel.messaging.Message";
  private static final String MESSAGING_CONFIG_FQN = "io.kestrel.messaging.MessagingConfig";
  private static final String IN_MEMORY_BUS_FQN = "io.kestrel.messaging.InMemoryMessageBus";

  private static final ClassName KAFKA_CONSUMER =
      ClassName.get("io.kestrel.messaging", "KafkaMessageConsumer");
  private static final ClassName IN_MEMORY_BUS =
      ClassName.get("io.kestrel.messaging", "InMemoryMessageBus");
  private static final ClassName BYTE_ARRAY_INPUT_STREAM =
      ClassName.get(ByteArrayInputStream.class);

  private final Set<String> analyzedMethods = new HashSet<>();
  private final List<ListenerSpec> listeners = new ArrayList<>();

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(MessageListener.class.getName(), Kestrel.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    trackApplication(roundEnv);
    for (Element el : roundEnv.getElementsAnnotatedWith(MessageListener.class)) {
      if (el instanceof ExecutableElement method) {
        analyzeListener(method);
      }
    }
  }

  @Override
  public void generate() {}

  @Override
  public Set<TypeElement> requiredBeans() {
    if (hasErrors() || listeners.isEmpty()) {
      return Set.of();
    }
    Set<TypeElement> required = new LinkedHashSet<>();
    for (ListenerSpec spec : listeners) {
      required.add(spec.owner());
    }
    return required;
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    if (!hasApplication() || hasErrors() || listeners.isEmpty()) {
      return List.of();
    }
    List<ListenerSpec> sorted =
        listeners.stream()
            .sorted(
                Comparator.comparing(ListenerSpec::topic)
                    .thenComparing(s -> s.method().getSimpleName().toString()))
            .toList();

    List<CodeBlock> blocks = new ArrayList<>();
    List<@Nullable String> codecVars = emitCodecs(sorted, blocks);

    Optional<CodeBlock> wiredConfig = wiring.resolveOptional(MESSAGING_CONFIG_FQN);
    if (wiredConfig.isPresent()) {
      blocks.add(emitKafkaWiring(builderVar, wiredConfig.get(), sorted, codecVars, wiring));
      return blocks;
    }

    Optional<CodeBlock> wiredBus = wiring.resolveOptional(IN_MEMORY_BUS_FQN);
    if (wiredBus.isPresent()) {
      blocks.add(emitBusSubscriptions(wiredBus.get(), sorted, codecVars, wiring));
      return blocks;
    }

    blocks.add(CodeBlock.of("var kestrelMessageBus = $T.create();\n", IN_MEMORY_BUS));
    blocks.add(emitBusSubscriptions(CodeBlock.of("kestrelMessageBus"), sorted, codecVars, wiring));
    blocks.add(CodeBlock.of("$L.addComponent(kestrelMessageBus);\n", builderVar));
    return blocks;
  }

  private static List<@Nullable String> emitCodecs(
      List<ListenerSpec> sorted, List<CodeBlock> blocks) {
    MediaSupport.JsonCodecHoister hoister = new MediaSupport.JsonCodecHoister("msgCodec");
    List<@Nullable String> vars = new ArrayList<>(sorted.size());
    for (ListenerSpec spec : sorted) {
      vars.add(spec.kind() == ParamKind.JSON ? hoister.acquireVar(spec.paramType()) : null);
    }
    CodeBlock.Builder decls = CodeBlock.builder();
    hoister.emitDeclarations(decls);
    CodeBlock built = decls.build();
    if (!built.isEmpty()) {
      blocks.add(built);
    }
    return vars;
  }

  private static CodeBlock emitKafkaWiring(
      String builderVar,
      CodeBlock configExpr,
      List<ListenerSpec> sorted,
      List<@Nullable String> codecVars,
      BeanWiringContext wiring) {
    CodeBlock.Builder block =
        CodeBlock.builder()
            .add("$L.addComponent($T.builder($L)\n", builderVar, KAFKA_CONSUMER, configExpr);
    for (int i = 0; i < sorted.size(); i++) {
      ListenerSpec spec = sorted.get(i);
      CodeBlock handler = emitHandlerLambda(spec, codecVars.get(i), wiring);
      if (spec.groupId().isEmpty()) {
        block.add("    .subscribe($S, $L)\n", spec.topic(), handler);
      } else {
        block.add(
            "    .subscribe($S, $S, $L, $L)\n",
            spec.topic(),
            spec.groupId(),
            spec.concurrency(),
            handler);
      }
    }
    block.add("    .build());\n");
    return block.build();
  }

  private static CodeBlock emitBusSubscriptions(
      CodeBlock busExpr,
      List<ListenerSpec> sorted,
      List<@Nullable String> codecVars,
      BeanWiringContext wiring) {
    CodeBlock.Builder block = CodeBlock.builder();
    for (int i = 0; i < sorted.size(); i++) {
      ListenerSpec spec = sorted.get(i);
      CodeBlock handler = emitHandlerLambda(spec, codecVars.get(i), wiring);
      if (spec.groupId().isEmpty()) {
        block.add("$L.subscribe($S, $L);\n", busExpr, spec.topic(), handler);
      } else {
        block.add(
            "$L.subscribe($S, $S, $L, $L);\n",
            busExpr,
            spec.topic(),
            spec.groupId(),
            spec.concurrency(),
            handler);
      }
    }
    return block.build();
  }

  private static CodeBlock emitHandlerLambda(
      ListenerSpec spec, @Nullable String codecVar, BeanWiringContext wiring) {
    CodeBlock owner = wiring.resolve(spec.owner());
    String method = spec.method().getSimpleName().toString();
    return switch (spec.kind()) {
      case MESSAGE -> CodeBlock.of("$L::$L", owner, method);
      case STRING -> CodeBlock.of("msg -> $L.$L(msg.payloadAsString())", owner, method);
      case BYTES -> CodeBlock.of("msg -> $L.$L(msg.payload())", owner, method);
      case JSON ->
          CodeBlock.of(
              "msg -> $L.$L($L.read(new $T(msg.payload())))",
              owner,
              method,
              Objects.requireNonNull(codecVar),
              BYTE_ARRAY_INPUT_STREAM);
    };
  }

  private void analyzeListener(ExecutableElement method) {
    if (!(method.getEnclosingElement() instanceof TypeElement owner)) {
      return;
    }
    String key = ElementSupport.methodSignatureKey(method, requireEnv().getTypeUtils());
    if (!analyzedMethods.add(key)) {
      return;
    }
    if (!validateOwnerAndMethod(owner, method)) {
      return;
    }
    MessageListener ann = Objects.requireNonNull(method.getAnnotation(MessageListener.class));
    if (!validateAnnotation(method, ann)) {
      return;
    }
    ParamKind kind = classifyParam(method);
    if (kind != null) {
      listeners.add(
          new ListenerSpec(
              owner,
              method,
              ann.topic().trim(),
              ann.groupId().trim(),
              ann.concurrency(),
              kind,
              method.getParameters().getFirst().asType()));
    }
  }

  private boolean validateOwnerAndMethod(TypeElement owner, ExecutableElement method) {
    if (owner.getAnnotation(Singleton.class) == null
        && owner.getAnnotation(Kestrel.class) == null) {
      error(method, "@MessageListener must be declared inside a @Singleton or @Kestrel class");
      return false;
    }
    if (owner.getNestingKind().isNested() && !owner.getModifiers().contains(Modifier.STATIC)) {
      error(method, "Nested class declaring @MessageListener must be static");
      return false;
    }
    if (method.getModifiers().contains(Modifier.PRIVATE)
        || method.getModifiers().contains(Modifier.STATIC)) {
      error(method, "@MessageListener method must not be private or static");
      return false;
    }
    if (method.getReturnType().getKind() != TypeKind.VOID) {
      error(method, "@MessageListener method must return void");
      return false;
    }
    return true;
  }

  private boolean validateAnnotation(ExecutableElement method, MessageListener ann) {
    boolean ok = true;
    if (ann.topic().isBlank()) {
      error(method, "@MessageListener topic must not be blank");
      ok = false;
    }
    if (ann.concurrency() <= 0) {
      error(method, "@MessageListener concurrency must be > 0");
      ok = false;
    }
    return ok;
  }

  private @Nullable ParamKind classifyParam(ExecutableElement method) {
    if (method.getParameters().size() != 1) {
      error(method, "@MessageListener method must declare exactly 1 parameter");
      return null;
    }
    VariableElement param = method.getParameters().getFirst();
    TypeMirror type = param.asType();
    String fqn = type.toString();
    if (MESSAGE_FQN.equals(fqn)) {
      return ParamKind.MESSAGE;
    }
    if (String.class.getName().equals(fqn)) {
      return ParamKind.STRING;
    }
    if ("byte[]".equals(fqn)) {
      return ParamKind.BYTES;
    }
    if (MediaSupport.isJsonAnnotated(type)) {
      return ParamKind.JSON;
    }
    error(
        param,
        "@MessageListener parameter must be Message, String, byte[], or @Json-annotated type, got: "
            + fqn);
    return null;
  }

  private enum ParamKind {
    MESSAGE,
    STRING,
    BYTES,
    JSON
  }

  private record ListenerSpec(
      TypeElement owner,
      ExecutableElement method,
      String topic,
      String groupId,
      int concurrency,
      ParamKind kind,
      TypeMirror paramType) {}
}
