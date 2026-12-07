package io.kestrel.aot.features.idempotency;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;

import io.kestrel.aot.api.RouteGuardGenerator;
import io.kestrel.aot.api.RouteWrapperContext;
import io.kestrel.aot.idempotency.Idempotent;
import io.kestrel.aot.support.DurationSupport;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link RouteGuardGenerator} wrapping {@link Idempotent} route methods in {@code
 * IdempotencyFilter.execute(...)} after security and rate-limiting guards, with optional {@code
 * Principal::subject} key scoping when {@code kestrel-features-security} is on the classpath.
 */
@AutoService(RouteGuardGenerator.class)
public final class IdempotencyRouteGuardGenerator implements RouteGuardGenerator {

  private static final String STORE_FQN = "io.kestrel.idempotency.IdempotencyStore";
  private static final String SECURITY_CONTEXT_FQN = "io.kestrel.security.SecurityContext";
  private static final ClassName IN_MEMORY_STORE =
      ClassName.get("io.kestrel.idempotency", "InMemoryIdempotencyStore");
  private static final ClassName IDEMPOTENCY_FILTER =
      ClassName.get("io.kestrel.idempotency", "IdempotencyFilter");
  private static final ClassName SECURITY_CONTEXT =
      ClassName.get("io.kestrel.security", "SecurityContext");
  private static final ClassName PRINCIPAL = ClassName.get("io.kestrel.security", "Principal");

  private @Nullable ProcessingEnvironment processingEnv;
  private int filterCounter;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
    this.filterCounter = 0;
  }

  @Override
  public int order() {
    return 0;
  }

  @Override
  public Map<TypeElement, CodeBlock> optionalBeanFallbacks(
      TypeElement controller, List<ExecutableElement> methods) {
    boolean hasIdempotent =
        methods.stream().anyMatch(m -> m.getAnnotation(Idempotent.class) != null);
    if (!hasIdempotent) {
      return Map.of();
    }
    TypeElement storeType =
        Objects.requireNonNull(processingEnv).getElementUtils().getTypeElement(STORE_FQN);
    return storeType == null
        ? Map.of()
        : Map.of(storeType, CodeBlock.of("$T.builder().build()", IN_MEMORY_STORE));
  }

  @Override
  public Optional<UnaryOperator<CodeBlock>> generateRouteWrapper(
      TypeElement controller, ExecutableElement method, RouteWrapperContext context) {
    Idempotent ann = method.getAnnotation(Idempotent.class);
    String storeField = context.collaboratorFields().get(STORE_FQN);
    if (ann == null || storeField == null || ann.header().isBlank()) {
      return Optional.empty();
    }
    Duration ttl;
    try {
      ttl = DurationSupport.parsePositiveMillis(ann.ttl(), "@Idempotent ttl");
    } catch (IllegalArgumentException ignored) {
      return Optional.empty();
    }
    CodeBlock ttlLiteral = DurationSupport.toCodeBlock(ttl);
    CodeBlock keyScopeExpr = resolveKeyScopeExpression();
    boolean required = ann.required();
    String header = ann.header().trim();
    String filterField = "kestrelIdempotencyFilter" + filterCounter++;

    context
        .providerBuilder()
        .addField(
            FieldSpec.builder(IDEMPOTENCY_FILTER, filterField, Modifier.PRIVATE, Modifier.FINAL)
                .build());
    context
        .constructorBuilder()
        .addStatement(
            "this.$L = $T.builder($L).ttl($L).required($L).headerName($S).build()",
            filterField,
            IDEMPOTENCY_FILTER,
            storeField,
            ttlLiteral,
            required,
            header);

    return Optional.of(
        innerBody ->
            CodeBlock.builder()
                .beginControlFlow(
                    "this.$L.execute($L, $L, $L, ($L, $L) ->",
                    filterField,
                    context.outerReqVar(),
                    context.outerResVar(),
                    keyScopeExpr,
                    context.innerReqVar(),
                    context.innerResVar())
                .add(innerBody)
                .unindent()
                .add("});\n")
                .build());
  }

  private CodeBlock resolveKeyScopeExpression() {
    ProcessingEnvironment env = Objects.requireNonNull(processingEnv);
    if (env.getElementUtils().getTypeElement(SECURITY_CONTEXT_FQN) != null) {
      return CodeBlock.of(
          "$T.current().map($T::subject).orElse(null)", SECURITY_CONTEXT, PRINCIPAL);
    }
    return CodeBlock.of("null");
  }
}
