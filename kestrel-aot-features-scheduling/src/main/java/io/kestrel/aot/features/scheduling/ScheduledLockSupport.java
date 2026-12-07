package io.kestrel.aot.features.scheduling;

import java.util.Map;
import java.util.Optional;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;

import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.support.DurationSupport;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * Package-private compile-time bridge detecting {@code @DistributedLock} on {@code @Scheduled}
 * methods without introducing a Maven dependency on {@code kestrel-aot-features-locks-api}.
 */
final class ScheduledLockSupport {

  private static final String DISTRIBUTED_LOCK_ANN = "io.kestrel.aot.locks.DistributedLock";
  private static final String LOCK_MANAGER_FQN = "io.kestrel.locks.LockManager";
  private static final ClassName IN_MEMORY_LOCK_MANAGER =
      ClassName.get("io.kestrel.locks", "InMemoryLockManager");

  private ScheduledLockSupport() {}

  static @Nullable LockSpec extractLockSpec(ExecutableElement method) {
    for (AnnotationMirror mirror : method.getAnnotationMirrors()) {
      if (mirror.getAnnotationType().asElement() instanceof TypeElement te
          && DISTRIBUTED_LOCK_ANN.equals(te.getQualifiedName().toString())) {
        return parseLockMirror(mirror);
      }
    }
    return null;
  }

  private static @Nullable LockSpec parseLockMirror(AnnotationMirror mirror) {
    String name = "";
    String lease = "PT30S";
    String waitTimeout = "PT0S";
    String onBusy = "SKIP";
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry :
        mirror.getElementValues().entrySet()) {
      String key = entry.getKey().getSimpleName().toString();
      String val = String.valueOf(entry.getValue().getValue()).trim();
      if ("name".equals(key)) {
        name = val;
      } else if ("lease".equals(key)) {
        lease = val;
      } else if ("waitTimeout".equals(key)) {
        waitTimeout = val;
      } else if ("onBusy".equals(key)) {
        onBusy = val;
      }
    }
    return name.isEmpty() ? null : new LockSpec(name, lease, waitTimeout, onBusy);
  }

  static @Nullable String validateLockSpec(LockSpec lock) {
    try {
      DurationSupport.parsePositiveMillis(lock.lease(), "@DistributedLock lease");
      DurationSupport.parseNonNegative(lock.waitTimeout(), "@DistributedLock waitTimeout");
      return null;
    } catch (IllegalArgumentException e) {
      return e.getMessage();
    }
  }

  static CodeBlock resolveOrHoistLockManager(
      ProcessingEnvironment env, @Nullable BeanWiringContext wiring, CodeBlock.Builder preamble) {
    Optional<CodeBlock> wired =
        wiring != null ? wiring.resolveOptional(LOCK_MANAGER_FQN) : Optional.empty();
    if (wired.isPresent()) {
      return wired.get();
    }
    preamble.add("var kestrelLockManager = $T.create();\n", IN_MEMORY_LOCK_MANAGER);
    return CodeBlock.of("kestrelLockManager");
  }

  static void appendLockedRun(
      CodeBlock.Builder block,
      CodeBlock lockManagerExpr,
      LockSpec lock,
      CodeBlock ownerExpr,
      String methodName) {
    CodeBlock leaseExpr =
        DurationSupport.toCodeBlock(
            DurationSupport.parsePositiveMillis(lock.lease(), "@DistributedLock lease"));
    if ("THROW".equals(lock.onBusy())) {
      CodeBlock waitExpr =
          DurationSupport.toCodeBlock(
              DurationSupport.parseNonNegative(lock.waitTimeout(), "@DistributedLock waitTimeout"));
      block
          .add(
              "        .run(() -> $L.withLockVoid($S, $L, $L, ",
              lockManagerExpr,
              lock.name(),
              leaseExpr,
              waitExpr)
          .add(ownerExpr)
          .add("::$L)))\n", methodName);
    } else {
      block
          .add(
              "        .run(() -> $L.tryWithLockVoid($S, $L, ",
              lockManagerExpr,
              lock.name(),
              leaseExpr)
          .add(ownerExpr)
          .add("::$L)))\n", methodName);
    }
  }

  record LockSpec(String name, String lease, String waitTimeout, String onBusy) {}
}
