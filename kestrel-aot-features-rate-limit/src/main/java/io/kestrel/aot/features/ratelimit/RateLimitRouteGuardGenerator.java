package io.kestrel.aot.features.ratelimit;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;

import io.kestrel.aot.api.RouteGuardGenerator;
import io.kestrel.aot.ratelimit.RateLimit;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.TypeSpec;

/**
 * Compile-time {@link RouteGuardGenerator} emitting direct {@code RateLimiter} fields and {@code
 * enforce(req, res)} guards into generated {@code *_RouteProvider} classes.
 */
@AutoService(RouteGuardGenerator.class)
public class RateLimitRouteGuardGenerator implements RouteGuardGenerator {

  private static final ClassName RATE_LIMITER =
      ClassName.get("io.kestrel.ratelimit", "RateLimiter");
  private static final ClassName RATE_LIMIT_KEY =
      ClassName.get("io.kestrel.ratelimit", "RateLimitKey");
  private static final ClassName DURATION = ClassName.get(Duration.class);

  private final Set<TypeSpec.Builder> classFieldsAdded = new HashSet<>();
  private final Map<TypeSpec.Builder, Integer> methodCounters = new HashMap<>();

  @Override
  public Optional<CodeBlock> generateRouteGuard(
      TypeElement controller,
      ExecutableElement method,
      TypeSpec.Builder providerBuilder,
      Map<String, String> collaboratorFields) {
    RateLimit methodAnn = method.getAnnotation(RateLimit.class);
    RateLimit classAnn = controller.getAnnotation(RateLimit.class);
    RateLimit effective = methodAnn != null ? methodAnn : classAnn;
    if (effective == null || !RateLimitValidator.isValid(effective)) {
      return Optional.empty();
    }

    String fieldName;
    if (methodAnn != null) {
      int idx = methodCounters.merge(providerBuilder, 1, Integer::sum);
      fieldName = "kestrelRateLimiter_" + method.getSimpleName() + "_" + idx;
      providerBuilder.addField(buildLimiterField(fieldName, effective));
    } else {
      fieldName = "kestrelRateLimiter_class";
      if (classFieldsAdded.add(providerBuilder)) {
        providerBuilder.addField(buildLimiterField(fieldName, effective));
      }
    }

    CodeBlock guard =
        CodeBlock.builder()
            .beginControlFlow("if (!this.$L.enforce(req, res))", fieldName)
            .addStatement("return")
            .endControlFlow()
            .build();
    return Optional.of(guard);
  }

  private static FieldSpec buildLimiterField(String fieldName, RateLimit ann) {
    CodeBlock.Builder init =
        CodeBlock.builder()
            .add(
                "$T.builder().permits($L).period($T.parse($S))",
                RATE_LIMITER,
                ann.requests(),
                DURATION,
                ann.per().trim());
    if (ann.burst() > 0) {
      init.add(".burst($L)", ann.burst());
    }
    if (ann.key() == RateLimit.Key.HEADER) {
      init.add(".keyHeader($S)", ann.header().trim());
    } else {
      init.add(".key($T.$L)", RATE_LIMIT_KEY, ann.key().name());
    }
    init.add(".build()");

    return FieldSpec.builder(RATE_LIMITER, fieldName, Modifier.PRIVATE, Modifier.FINAL)
        .initializer(init.build())
        .build();
  }
}
