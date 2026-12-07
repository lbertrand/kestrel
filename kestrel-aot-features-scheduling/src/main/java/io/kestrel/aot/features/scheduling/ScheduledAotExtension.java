package io.kestrel.aot.features.scheduling;

import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Singleton;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.scheduling.Scheduled;
import io.kestrel.aot.support.AbstractKestrelAotExtension;
import io.kestrel.aot.support.DurationSupport;
import io.kestrel.aot.support.ElementSupport;
import io.kestrel.scheduling.CronExpression;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * AOT extension that validates {@link Scheduled} methods at build time and wires them directly into
 * {@code io.kestrel.scheduling.Scheduler} inside the generated application bootstrap.
 */
@AutoService(KestrelAotExtension.class)
public class ScheduledAotExtension extends AbstractKestrelAotExtension {

  private static final ClassName SCHEDULER_CLASS =
      ClassName.get("io.kestrel.scheduling", "Scheduler");
  private static final ClassName OVERLAP_POLICY_CLASS =
      ClassName.get("io.kestrel.scheduling", "OverlapPolicy");
  private static final ClassName ZONE_ID_CLASS = ClassName.get(ZoneId.class);

  private final Set<String> analyzedMethods = new HashSet<>();
  private final Set<String> taskNames = new HashSet<>();
  private final List<ScheduledSpec> specs = new ArrayList<>();
  private final java.util.Map<String, ScheduledLockSupport.LockSpec> lockSpecs =
      new java.util.HashMap<>();

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(Scheduled.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(Scheduled.class)) {
      if (element instanceof ExecutableElement method) {
        analyzeScheduledMethod(method);
      }
    }
  }

  @Override
  public void generate() {}

  @Override
  public Set<TypeElement> requiredBeans() {
    if (hasErrors() || specs.isEmpty()) {
      return Set.of();
    }
    Set<TypeElement> required = new LinkedHashSet<>();
    for (ScheduledSpec spec : specs) {
      required.add(spec.owner());
    }
    return required;
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar) {
    return contributeToApplication(builderVar, null);
  }

  @Override
  public List<CodeBlock> contributeToApplication(
      String builderVar, @Nullable BeanWiringContext wiring) {
    if (hasErrors() || specs.isEmpty()) {
      return List.of();
    }
    List<ScheduledSpec> sorted =
        specs.stream().sorted(Comparator.comparing(ScheduledSpec::name)).toList();
    CodeBlock.Builder preamble = CodeBlock.builder();
    CodeBlock lockManagerExpr =
        lockSpecs.isEmpty()
            ? null
            : ScheduledLockSupport.resolveOrHoistLockManager(requireEnv(), wiring, preamble);
    CodeBlock.Builder block =
        CodeBlock.builder()
            .add(preamble.build())
            .add("$L.addComponent($T.builder()\n", builderVar, SCHEDULER_CLASS);
    for (ScheduledSpec spec : sorted) {
      block.add("    .task($S, task -> task\n", spec.name());
      appendTrigger(block, spec);
      if (spec.initialDelay() != null) {
        block.add("        .initialDelay($L)\n", DurationSupport.toCodeBlock(spec.initialDelay()));
      }
      block.add("        .overlap($T.$L)\n", OVERLAP_POLICY_CLASS, spec.overlap().name());
      CodeBlock ownerExpr =
          wiring != null
              ? wiring.resolve(spec.owner())
              : CodeBlock.of("new $T()", ClassName.get(spec.owner()));
      ScheduledLockSupport.LockSpec lock = lockSpecs.get(spec.name());
      if (lock != null && lockManagerExpr != null) {
        ScheduledLockSupport.appendLockedRun(
            block, lockManagerExpr, lock, ownerExpr, spec.methodName());
      } else {
        block.add("        .run(").add(ownerExpr).add("::$L))\n", spec.methodName());
      }
    }
    block.add("    .build());\n");
    return List.of(block.build());
  }

  private static void appendTrigger(CodeBlock.Builder block, ScheduledSpec spec) {
    if (spec.triggerKind() == TriggerKind.EVERY) {
      block.add(
          "        .every($L)\n",
          DurationSupport.toCodeBlock(Objects.requireNonNull(spec.triggerDuration())));
    } else if (spec.triggerKind() == TriggerKind.FIXED_DELAY) {
      block.add(
          "        .fixedDelay($L)\n",
          DurationSupport.toCodeBlock(Objects.requireNonNull(spec.triggerDuration())));
    } else {
      block.add(
          "        .cron($S, $T.of($S))\n", spec.cronExpression(), ZONE_ID_CLASS, spec.zone());
    }
  }

  private void analyzeScheduledMethod(ExecutableElement method) {
    if (!(method.getEnclosingElement() instanceof TypeElement owner)) {
      return;
    }
    String methodKey = ElementSupport.methodSignatureKey(method, requireEnv().getTypeUtils());
    if (!analyzedMethods.add(methodKey)) {
      return;
    }
    if (!validateOwner(owner, method) || !validateMethodSignature(method)) {
      markError();
      return;
    }
    Scheduled ann = method.getAnnotation(Scheduled.class);
    ScheduledSpec spec = validateAndBuildSpec(owner, method, ann);
    if (spec == null) {
      markError();
      return;
    }
    if (!taskNames.add(spec.name())) {
      reportError("Duplicate @Scheduled task name '" + spec.name() + "'", method);
      return;
    }
    ScheduledLockSupport.LockSpec lock = ScheduledLockSupport.extractLockSpec(method);
    if (lock != null) {
      String lockError = ScheduledLockSupport.validateLockSpec(lock);
      if (lockError != null) {
        reportError(lockError, method);
        return;
      }
      lockSpecs.put(spec.name(), lock);
    }
    specs.add(spec);
  }

  private boolean validateOwner(TypeElement owner, ExecutableElement method) {
    if (owner.getKind() != ElementKind.CLASS
        || owner.getModifiers().contains(Modifier.ABSTRACT)
        || owner.getModifiers().contains(Modifier.PRIVATE)) {
      reportError(
          "@Scheduled declaring class must be a concrete non-private class: "
              + owner.getQualifiedName(),
          method);
      return false;
    }
    if (owner.getNestingKind().isNested() && !owner.getModifiers().contains(Modifier.STATIC)) {
      reportError(
          "@Scheduled nested declaring class must be static: " + owner.getQualifiedName(), method);
      return false;
    }
    if (owner.getAnnotation(Singleton.class) == null
        && owner.getAnnotation(Kestrel.class) == null) {
      reportError(
          "@Scheduled declaring class must be annotated with @Singleton or @Kestrel: "
              + owner.getQualifiedName(),
          method);
      return false;
    }
    return true;
  }

  private boolean validateMethodSignature(ExecutableElement method) {
    if (method.getModifiers().contains(Modifier.PRIVATE)
        || method.getModifiers().contains(Modifier.STATIC)
        || method.getModifiers().contains(Modifier.ABSTRACT)) {
      reportError(
          "@Scheduled method must not be private, static, or abstract: " + method.getSimpleName(),
          method);
      return false;
    }
    if (!method.getParameters().isEmpty()) {
      reportError("@Scheduled method must take zero parameters: " + method.getSimpleName(), method);
      return false;
    }
    if (method.getReturnType().getKind() != TypeKind.VOID) {
      reportError("@Scheduled method must return void: " + method.getSimpleName(), method);
      return false;
    }
    return true;
  }

  private @Nullable ScheduledSpec validateAndBuildSpec(
      TypeElement owner, ExecutableElement method, Scheduled ann) {
    String every = ann.every().trim();
    String fixedDelay = ann.fixedDelay().trim();
    String cron = ann.cron().trim();
    int triggers =
        (every.isEmpty() ? 0 : 1) + (fixedDelay.isEmpty() ? 0 : 1) + (cron.isEmpty() ? 0 : 1);
    if (triggers != 1) {
      reportError("@Scheduled must specify exactly one of every, fixedDelay, or cron", method);
      return null;
    }
    String explicitName = ann.name().trim();
    String taskName =
        explicitName.isEmpty()
            ? owner.getSimpleName() + "." + method.getSimpleName()
            : explicitName;
    String methodName = method.getSimpleName().toString();
    String initialDelayRaw = ann.initialDelay().trim();
    if (!cron.isEmpty()) {
      return buildCronSpec(taskName, owner, methodName, cron, initialDelayRaw, ann, method);
    }
    Duration initialDelay = null;
    if (!initialDelayRaw.isEmpty()) {
      initialDelay = parseNonNegativeDuration(initialDelayRaw, "initialDelay", method);
      if (initialDelay == null) {
        return null;
      }
    }
    return buildIntervalSpec(taskName, owner, method, ann, initialDelay);
  }

  private @Nullable ScheduledSpec buildIntervalSpec(
      String taskName,
      TypeElement owner,
      ExecutableElement method,
      Scheduled ann,
      @Nullable Duration initialDelay) {
    String every = ann.every().trim();
    String fixedDelay = ann.fixedDelay().trim();
    String methodName = method.getSimpleName().toString();
    String zone = ann.zone().trim();
    if (!every.isEmpty()) {
      Duration everyDuration = parsePositiveDuration(every, "every", method);
      if (everyDuration == null) {
        return null;
      }
      return new ScheduledSpec(
          taskName,
          owner,
          methodName,
          TriggerKind.EVERY,
          everyDuration,
          "",
          initialDelay,
          zone,
          ann.overlap());
    }
    Duration fixedDelayDuration = parsePositiveDuration(fixedDelay, "fixedDelay", method);
    if (fixedDelayDuration == null) {
      return null;
    }
    if (ann.overlap() == Scheduled.Overlap.ALLOW_CONCURRENT) {
      reportError("@Scheduled fixedDelay cannot be combined with ALLOW_CONCURRENT", method);
      return null;
    }
    return new ScheduledSpec(
        taskName,
        owner,
        methodName,
        TriggerKind.FIXED_DELAY,
        fixedDelayDuration,
        "",
        initialDelay,
        zone,
        ann.overlap());
  }

  private @Nullable ScheduledSpec buildCronSpec(
      String taskName,
      TypeElement owner,
      String methodName,
      String cron,
      String initialDelay,
      Scheduled ann,
      ExecutableElement method) {
    if (!initialDelay.isEmpty()) {
      reportError("@Scheduled cron cannot be combined with initialDelay", method);
      return null;
    }
    String zone = ann.zone().trim();
    if (!validateCronAndZone(cron, zone, method)) {
      return null;
    }
    return new ScheduledSpec(
        taskName, owner, methodName, TriggerKind.CRON, null, cron, null, zone, ann.overlap());
  }

  private @Nullable Duration parsePositiveDuration(
      String raw, String attr, ExecutableElement method) {
    try {
      return DurationSupport.parsePositive(raw, "@Scheduled " + attr);
    } catch (IllegalArgumentException e) {
      reportError(
          Objects.requireNonNullElse(e.getMessage(), "@Scheduled " + attr + " is invalid: " + raw),
          method);
      return null;
    }
  }

  private @Nullable Duration parseNonNegativeDuration(
      String raw, String attr, ExecutableElement method) {
    try {
      return DurationSupport.parseNonNegative(raw, "@Scheduled " + attr);
    } catch (IllegalArgumentException e) {
      reportError(
          Objects.requireNonNullElse(e.getMessage(), "@Scheduled " + attr + " is invalid: " + raw),
          method);
      return null;
    }
  }

  private boolean validateCronAndZone(String cron, String zone, ExecutableElement method) {
    try {
      CronExpression.parse(cron);
    } catch (IllegalArgumentException e) {
      reportError("@Scheduled invalid cron expression '" + cron + "': " + e.getMessage(), method);
      return false;
    }
    if (zone.isEmpty()) {
      reportError("@Scheduled zone must not be blank", method);
      return false;
    }
    try {
      ZoneId.of(zone);
    } catch (RuntimeException e) {
      reportError("@Scheduled invalid ZoneId '" + zone + "'", method);
      return false;
    }
    return true;
  }

  private void reportError(String message, Element element) {
    error(element, message);
  }

  private enum TriggerKind {
    EVERY,
    FIXED_DELAY,
    CRON
  }

  private record ScheduledSpec(
      String name,
      TypeElement owner,
      String methodName,
      TriggerKind triggerKind,
      @Nullable Duration triggerDuration,
      String cronExpression,
      @Nullable Duration initialDelay,
      String zone,
      Scheduled.Overlap overlap) {}
}
