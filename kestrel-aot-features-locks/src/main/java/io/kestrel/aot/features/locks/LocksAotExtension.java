package io.kestrel.aot.features.locks;

import java.io.IOException;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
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
import io.kestrel.aot.locks.BusyPolicy;
import io.kestrel.aot.locks.DistributedLock;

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
 * Compile-time {@link KestrelAotExtension} validating {@link DistributedLock} methods and
 * generating zero-reflection {@code *_Locked} delegates for {@code @Singleton} beans.
 */
@AutoService(KestrelAotExtension.class)
public class LocksAotExtension implements KestrelAotExtension {

  private static final String SCHEDULED_ANN_FQN = "io.kestrel.aot.scheduling.Scheduled";
  private static final String GENERATED_DEFAULT_PACKAGE = "io.kestrel.generated";

  private static final ClassName LOCK_MANAGER = ClassName.get("io.kestrel.locks", "LockManager");
  private static final ClassName IN_MEMORY_LOCK_MANAGER =
      ClassName.get("io.kestrel.locks", "InMemoryLockManager");
  private static final ClassName DURATION = ClassName.get(Duration.class);

  private @Nullable ProcessingEnvironment processingEnv;
  private final Map<TypeElement, List<LockedMethod>> singletonMethods = new LinkedHashMap<>();
  private final Set<String> analyzedMethods = new java.util.HashSet<>();
  private final Set<TypeElement> generatedOwners = new java.util.HashSet<>();
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(DistributedLock.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element el : roundEnv.getElementsAnnotatedWith(DistributedLock.class)) {
      if (el instanceof ExecutableElement method) {
        analyzeMethod(method);
      }
    }
  }

  @Override
  public void generateInitial() throws IOException {
    if (hasErrors) {
      return;
    }
    for (Map.Entry<TypeElement, List<LockedMethod>> entry : singletonMethods.entrySet()) {
      TypeElement owner = entry.getKey();
      if (generatedOwners.add(owner)) {
        writeLockedWrapper(owner, entry.getValue());
      }
    }
  }

  @Override
  public void generate() {}

  private void analyzeMethod(ExecutableElement method) {
    if (!(method.getEnclosingElement() instanceof TypeElement owner)) {
      return;
    }
    String key = owner.getQualifiedName() + "#" + method.getSimpleName();
    if (!analyzedMethods.add(key)) {
      return;
    }
    boolean isScheduled = hasAnnotationFqn(method, SCHEDULED_ANN_FQN);
    boolean validOwner =
        owner.getAnnotation(Singleton.class) != null
            || (isScheduled && owner.getAnnotation(Kestrel.class) != null);
    if (!validOwner) {
      error(method, "@DistributedLock must be declared inside a @Singleton bean");
      return;
    }
    if (method.getModifiers().contains(Modifier.PRIVATE)
        || method.getModifiers().contains(Modifier.STATIC)) {
      error(method, "@DistributedLock method must not be private or static");
      return;
    }
    DistributedLock ann = Objects.requireNonNull(method.getAnnotation(DistributedLock.class));
    if (!validateAttributes(method, ann)) {
      return;
    }
    if (!isScheduled) {
      singletonMethods
          .computeIfAbsent(owner, ignored -> new ArrayList<>())
          .add(
              new LockedMethod(
                  method,
                  ann.name().trim(),
                  ann.lease().trim(),
                  ann.waitTimeout().trim(),
                  ann.onBusy()));
    }
  }

  private boolean validateAttributes(ExecutableElement method, DistributedLock ann) {
    boolean ok = true;
    if (ann.name().isBlank()) {
      error(method, "@DistributedLock name must not be blank");
      ok = false;
    }
    if (!isPositiveDuration(ann.lease().trim())) {
      error(
          method,
          "@DistributedLock lease must be a positive ISO-8601 duration (>= 1ms), got '"
              + ann.lease()
              + "'");
      ok = false;
    }
    if (!isNonNegativeDuration(ann.waitTimeout().trim())) {
      error(
          method,
          "@DistributedLock waitTimeout must be a non-negative ISO-8601 duration, got '"
              + ann.waitTimeout()
              + "'");
      ok = false;
    }
    if (ann.onBusy() == BusyPolicy.SKIP && !isVoidOrOptional(method.getReturnType())) {
      error(
          method, "@DistributedLock with BusyPolicy.SKIP requires a void or Optional return type");
      ok = false;
    }
    return ok;
  }

  private void writeLockedWrapper(TypeElement owner, List<LockedMethod> methods)
      throws IOException {
    String pkg = requireEnv().getElementUtils().getPackageOf(owner).getQualifiedName().toString();
    if (pkg.isEmpty()) {
      pkg = GENERATED_DEFAULT_PACKAGE;
    }
    String wrapperName = owner.getSimpleName() + "_Locked";
    ClassName ownerClass = ClassName.get(owner);

    TypeSpec.Builder type =
        TypeSpec.classBuilder(wrapperName)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addField(ownerClass, "delegate", Modifier.PRIVATE, Modifier.FINAL)
            .addField(LOCK_MANAGER, "lockManager", Modifier.PRIVATE, Modifier.FINAL)
            .addMethod(
                MethodSpec.constructorBuilder()
                    .addModifiers(Modifier.PUBLIC)
                    .addParameter(ownerClass, "delegate")
                    .addStatement("this(delegate, $T.create())", IN_MEMORY_LOCK_MANAGER)
                    .build())
            .addMethod(
                MethodSpec.constructorBuilder()
                    .addModifiers(Modifier.PUBLIC)
                    .addParameter(ownerClass, "delegate")
                    .addParameter(LOCK_MANAGER, "lockManager")
                    .addStatement(
                        "this.delegate = $T.requireNonNull(delegate, \"delegate must not be null\")",
                        Objects.class)
                    .addStatement(
                        "this.lockManager = $T.requireNonNull(lockManager, \"lockManager must not be null\")",
                        Objects.class)
                    .build());

    for (LockedMethod lm : methods) {
      type.addMethod(buildWrappedMethod(lm));
    }
    JavaFile.builder(pkg, type.build()).build().writeTo(requireEnv().getFiler());
  }

  private static MethodSpec buildWrappedMethod(LockedMethod lm) {
    ExecutableElement method = lm.method();
    MethodSpec.Builder mb =
        MethodSpec.methodBuilder(method.getSimpleName().toString())
            .addModifiers(Modifier.PUBLIC)
            .returns(TypeName.get(method.getReturnType()));
    List<String> argNames = new ArrayList<>();
    for (VariableElement param : method.getParameters()) {
      String name = param.getSimpleName().toString();
      argNames.add(name);
      mb.addParameter(ParameterSpec.builder(TypeName.get(param.asType()), name).build());
    }
    CodeBlock call =
        CodeBlock.of("delegate.$L($L)", method.getSimpleName(), String.join(", ", argNames));
    emitLockBody(mb, lm, method.getReturnType(), call);
    return mb.build();
  }

  private static void emitLockBody(
      MethodSpec.Builder mb, LockedMethod lm, TypeMirror returnType, CodeBlock call) {
    boolean isVoid = returnType.getKind() == TypeKind.VOID;
    if (lm.onBusy() == BusyPolicy.SKIP) {
      if (isVoid) {
        mb.addStatement(
            "lockManager.tryWithLockVoid($S, $T.parse($S), () -> $L)",
            lm.lockName(),
            DURATION,
            lm.lease(),
            call);
      } else {
        mb.addStatement(
            "return lockManager.tryWithLock($S, $T.parse($S), () -> $L).orElse($T.empty())",
            lm.lockName(),
            DURATION,
            lm.lease(),
            call,
            Optional.class);
      }
      return;
    }
    if (isVoid) {
      mb.addStatement(
          "lockManager.withLockVoid($S, $T.parse($S), $T.parse($S), () -> $L)",
          lm.lockName(),
          DURATION,
          lm.lease(),
          DURATION,
          lm.waitTimeout(),
          call);
    } else {
      mb.addStatement(
          "return lockManager.withLock($S, $T.parse($S), $T.parse($S), () -> $L)",
          lm.lockName(),
          DURATION,
          lm.lease(),
          DURATION,
          lm.waitTimeout(),
          call);
    }
  }

  private static boolean isVoidOrOptional(TypeMirror returnType) {
    if (returnType.getKind() == TypeKind.VOID) {
      return true;
    }
    return returnType instanceof DeclaredType dt
        && dt.asElement() instanceof TypeElement te
        && "java.util.Optional".equals(te.getQualifiedName().toString());
  }

  private static boolean hasAnnotationFqn(Element element, String fqn) {
    for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
      if (mirror.getAnnotationType().asElement() instanceof TypeElement te
          && fqn.equals(te.getQualifiedName().toString())) {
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

  private static boolean isNonNegativeDuration(String raw) {
    if (raw.isEmpty()) {
      return false;
    }
    try {
      return !Duration.parse(raw).isNegative();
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

  private record LockedMethod(
      ExecutableElement method,
      String lockName,
      String lease,
      String waitTimeout,
      BusyPolicy onBusy) {}
}
