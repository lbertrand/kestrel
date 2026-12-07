package io.kestrel.aot.features.locks;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Singleton;
import io.kestrel.aot.locks.BusyPolicy;
import io.kestrel.aot.locks.DistributedLock;
import io.kestrel.aot.support.AbstractKestrelAotExtension;
import io.kestrel.aot.support.AnnotationMirrors;
import io.kestrel.aot.support.DurationSupport;
import io.kestrel.aot.support.ElementSupport;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterSpec;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;

/**
 * Compile-time {@link KestrelAotExtension} validating {@link DistributedLock} methods and
 * generating zero-reflection {@code *_Locked} delegates for {@code @Singleton} beans.
 */
@AutoService(KestrelAotExtension.class)
public class LocksAotExtension extends AbstractKestrelAotExtension {

  private static final String SCHEDULED_ANN_FQN = "io.kestrel.aot.scheduling.Scheduled";
  private static final String GENERATED_DEFAULT_PACKAGE = "io.kestrel.generated";

  private static final ClassName LOCK_MANAGER = ClassName.get("io.kestrel.locks", "LockManager");
  private static final ClassName IN_MEMORY_LOCK_MANAGER =
      ClassName.get("io.kestrel.locks", "InMemoryLockManager");

  private final Map<TypeElement, List<LockedMethod>> singletonMethods = new LinkedHashMap<>();
  private final Set<String> analyzedMethods = new HashSet<>();
  private final Set<TypeElement> generatedOwners = new HashSet<>();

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
  public void generate() throws IOException {
    if (hasErrors()) {
      return;
    }
    for (Map.Entry<TypeElement, List<LockedMethod>> entry : singletonMethods.entrySet()) {
      TypeElement owner = entry.getKey();
      if (generatedOwners.add(owner)) {
        writeLockedWrapper(owner, entry.getValue());
      }
    }
  }

  private void analyzeMethod(ExecutableElement method) {
    if (!(method.getEnclosingElement() instanceof TypeElement owner)) {
      return;
    }
    String key = ElementSupport.methodSignatureKey(method, requireEnv().getTypeUtils());
    if (!analyzedMethods.add(key)) {
      return;
    }
    boolean isScheduled = AnnotationMirrors.hasAnnotation(method, SCHEDULED_ANN_FQN);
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
    LockedMethod parsed = validateAttributes(method, ann);
    if (parsed != null && !isScheduled) {
      singletonMethods.computeIfAbsent(owner, ignored -> new ArrayList<>()).add(parsed);
    }
  }

  private @org.jspecify.annotations.Nullable LockedMethod validateAttributes(
      ExecutableElement method, DistributedLock ann) {
    boolean ok = true;
    if (ann.name().isBlank()) {
      error(method, "@DistributedLock name must not be blank");
      ok = false;
    }
    Duration lease = parseDurationOrReport(method, ann.lease(), "@DistributedLock lease", true);
    Duration waitTimeout =
        parseDurationOrReport(method, ann.waitTimeout(), "@DistributedLock waitTimeout", false);
    if (ann.onBusy() == BusyPolicy.SKIP) {
      ok &= validateSkipPolicy(method, waitTimeout);
    }
    return ok && lease != null && waitTimeout != null
        ? new LockedMethod(method, ann.name().trim(), lease, waitTimeout, ann.onBusy())
        : null;
  }

  private @org.jspecify.annotations.Nullable Duration parseDurationOrReport(
      ExecutableElement method, String raw, String label, boolean positive) {
    try {
      return positive
          ? DurationSupport.parsePositiveMillis(raw, label)
          : DurationSupport.parseNonNegative(raw, label);
    } catch (IllegalArgumentException e) {
      error(method, e.getMessage() != null ? e.getMessage() : "Invalid " + label);
      return null;
    }
  }

  private boolean validateSkipPolicy(
      ExecutableElement method, @org.jspecify.annotations.Nullable Duration waitTimeout) {
    boolean ok = true;
    if (!isVoidOrOptional(method.getReturnType())) {
      error(
          method, "@DistributedLock with BusyPolicy.SKIP requires a void or Optional return type");
      ok = false;
    }
    if (waitTimeout != null && !waitTimeout.isZero()) {
      error(
          method, "@DistributedLock waitTimeout must be zero (PT0S) when onBusy = BusyPolicy.SKIP");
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
    String wrapperName = ElementSupport.enclosingSafeName(owner, "_Locked");
    ClassName ownerClass = ClassName.get(owner);

    TypeSpec.Builder type =
        TypeSpec.classBuilder(wrapperName)
            .addAnnotation(ElementSupport.generatedAnnotation())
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
        CodeBlock.of("this.delegate.$L($L)", method.getSimpleName(), String.join(", ", argNames));
    emitLockBody(mb, lm, method.getReturnType(), call);
    return mb.build();
  }

  private static void emitLockBody(
      MethodSpec.Builder mb, LockedMethod lm, TypeMirror returnType, CodeBlock call) {
    boolean isVoid = returnType.getKind() == TypeKind.VOID;
    CodeBlock leaseExpr = DurationSupport.toCodeBlock(lm.lease());
    if (lm.onBusy() == BusyPolicy.SKIP) {
      if (isVoid) {
        mb.addStatement(
            "this.lockManager.tryWithLockVoid($S, $L, () -> $L)", lm.lockName(), leaseExpr, call);
      } else {
        mb.addStatement(
            "return this.lockManager.tryWithLock($S, $L, () -> $L).orElse($T.empty())",
            lm.lockName(),
            leaseExpr,
            call,
            Optional.class);
      }
      return;
    }
    CodeBlock waitExpr = DurationSupport.toCodeBlock(lm.waitTimeout());
    if (isVoid) {
      mb.addStatement(
          "this.lockManager.withLockVoid($S, $L, $L, () -> $L)",
          lm.lockName(),
          leaseExpr,
          waitExpr,
          call);
    } else {
      mb.addStatement(
          "return this.lockManager.withLock($S, $L, $L, () -> $L)",
          lm.lockName(),
          leaseExpr,
          waitExpr,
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

  private record LockedMethod(
      ExecutableElement method,
      String lockName,
      Duration lease,
      Duration waitTimeout,
      BusyPolicy onBusy) {}
}
