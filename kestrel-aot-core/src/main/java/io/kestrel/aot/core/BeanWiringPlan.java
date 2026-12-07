package io.kestrel.aot.core;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.api.BeanWiringContext;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.TypeName;

/** Immutable compile-time wiring plan consumed by {@link CoreAotExtension}. */
final class BeanWiringPlan {

  static final String STARTUP_CONFIG_VAR = "startupConfig";
  static final String CONTROLLERS_VAR = "controllers";
  static final String OVERRIDES_VAR = "overrides";

  enum LifecycleKind {
    NONE,
    LIFECYCLE_COMPONENT,
    AUTO_CLOSEABLE
  }

  private final boolean hasErrors;
  private final @org.jspecify.annotations.Nullable CodeBlock configExpression;
  private final boolean needsConfig;
  private final List<WiredBean> orderedBeans;
  private final Map<String, String> varByQualifiedType;

  BeanWiringPlan(
      boolean hasErrors,
      @org.jspecify.annotations.Nullable CodeBlock configExpression,
      boolean needsConfig,
      List<WiredBean> orderedBeans,
      Map<String, String> varByQualifiedType) {
    this.hasErrors = hasErrors;
    this.configExpression = configExpression;
    this.needsConfig = needsConfig;
    this.orderedBeans = List.copyOf(orderedBeans);
    this.varByQualifiedType = Map.copyOf(varByQualifiedType);
  }

  static BeanWiringPlan empty() {
    return new BeanWiringPlan(false, null, false, List.of(), Map.of());
  }

  boolean hasErrors() {
    return hasErrors;
  }

  @org.jspecify.annotations.Nullable CodeBlock configExpression() {
    return configExpression;
  }

  boolean needsConfig() {
    return needsConfig;
  }

  List<WiredBean> orderedBeans() {
    return orderedBeans;
  }

  boolean isEmpty() {
    return !needsConfig && orderedBeans.isEmpty();
  }

  BeanWiringContext context(boolean testMode) {
    String cfgVar = needsConfig ? STARTUP_CONFIG_VAR : null;
    String filterVar = testMode ? CONTROLLERS_VAR : null;
    return new PlanWiringContext(cfgVar, testMode, filterVar, varByQualifiedType);
  }

  record WiredBean(
      String varName,
      TypeName declaredTestType,
      TypeMirror primaryType,
      List<TypeName> overrideKeys,
      LifecycleKind lifecycleKind,
      List<CodeBlock> paramPrepStatements,
      CodeBlock creationExpression) {}

  private static final class PlanWiringContext implements BeanWiringContext {

    private final @org.jspecify.annotations.Nullable String configVar;
    private final boolean testMode;
    private final @org.jspecify.annotations.Nullable String controllersFilterVar;
    private final Map<String, String> varByQualifiedType;

    private PlanWiringContext(
        @org.jspecify.annotations.Nullable String configVar,
        boolean testMode,
        @org.jspecify.annotations.Nullable String controllersFilterVar,
        Map<String, String> varByQualifiedType) {
      this.configVar = configVar;
      this.testMode = testMode;
      this.controllersFilterVar = controllersFilterVar;
      this.varByQualifiedType = varByQualifiedType;
    }

    @Override
    public CodeBlock resolve(TypeElement type) {
      String varName = varByQualifiedType.get(type.getQualifiedName().toString());
      if (varName != null) {
        return CodeBlock.of("$L", varName);
      }
      return CodeBlock.of("new $T()", ClassName.get(type));
    }

    @Override
    public Optional<CodeBlock> resolveOptional(TypeElement type) {
      return resolveOptional(type.getQualifiedName().toString());
    }

    @Override
    public Optional<CodeBlock> resolveOptional(String qualifiedTypeName) {
      String varName = varByQualifiedType.get(qualifiedTypeName);
      return varName != null ? Optional.of(CodeBlock.of("$L", varName)) : Optional.empty();
    }

    @Override
    public @org.jspecify.annotations.Nullable String configVar() {
      return configVar;
    }

    @Override
    public boolean isTestMode() {
      return testMode;
    }

    @Override
    public @org.jspecify.annotations.Nullable String controllersFilterVar() {
      return controllersFilterVar;
    }
  }
}
