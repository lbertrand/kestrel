package io.kestrel.aot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

import io.kestrel.aot.BeanWiringExtension.FactoryDef;
import io.kestrel.aot.BeanWiringExtension.SingletonDef;
import io.kestrel.aot.BeanWiringPlan.LifecycleKind;
import io.kestrel.aot.BeanWiringPlan.WiredBean;
import io.kestrel.aot.annotations.Value;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;

/**
 * Resolves compile-time bean dependencies, checks for missing/ambiguous/cyclic graphs, and builds a
 * deterministic topological instantiation plan for {@link CoreAotExtension}.
 */
final class BeanGraphPlanner {

  private static final String LIFECYCLE_COMPONENT = "io.kestrel.LifecycleComponent";
  private static final String AUTO_CLOSEABLE = "java.lang.AutoCloseable";

  private final ProcessingEnvironment env;
  private final Elements elements;
  private final Types types;
  private final @org.jspecify.annotations.Nullable TypeMirror lifecycleType;
  private final @org.jspecify.annotations.Nullable TypeMirror closeableType;

  private final Map<String, Producer> producersByKey = new TreeMap<>();
  private final Map<String, WiredBean> plannedByKey = new LinkedHashMap<>();
  private final Map<String, String> varByQualifiedType = new HashMap<>();
  private final Set<String> visiting = new LinkedHashSet<>();
  private final Set<String> visited = new HashSet<>();
  private final Map<String, Set<TypeName>> consumerExpectedTypes = new HashMap<>();
  private boolean needsConfig;
  private boolean hasErrors;
  private int varCounter;

  BeanGraphPlanner(ProcessingEnvironment env) {
    this.env = env;
    this.elements = env.getElementUtils();
    this.types = env.getTypeUtils();
    TypeElement lifecycleEl = elements.getTypeElement(LIFECYCLE_COMPONENT);
    TypeElement closeableEl = elements.getTypeElement(AUTO_CLOSEABLE);
    this.lifecycleType = lifecycleEl != null ? lifecycleEl.asType() : null;
    this.closeableType = closeableEl != null ? closeableEl.asType() : null;
  }

  BeanWiringPlan plan(
      @org.jspecify.annotations.Nullable BeanWiringExtension wiringExt,
      Set<TypeElement> requiredBeans,
      @org.jspecify.annotations.Nullable CodeBlock configExpression) {
    if (wiringExt != null && wiringExt.hasErrors()) {
      hasErrors = true;
    }
    if (configExpression != null) {
      needsConfig = true;
    }
    registerProducers(wiringExt, requiredBeans);
    List<String> roots = new ArrayList<>(producersByKey.keySet());
    for (String rootKey : roots) {
      visit(rootKey);
    }
    List<WiredBean> ordered = finalizeTestTypes();
    return new BeanWiringPlan(
        hasErrors, configExpression, needsConfig, ordered, varByQualifiedType);
  }

  private void registerProducers(
      @org.jspecify.annotations.Nullable BeanWiringExtension wiringExt,
      Set<TypeElement> requiredBeans) {
    if (wiringExt != null) {
      for (SingletonDef def : wiringExt.singletons().values()) {
        String key = def.type().getQualifiedName().toString();
        String qualifier = QualifierSupport.readQualifier(def.type(), env, () -> hasErrors = true);
        producersByKey.put(
            key, Producer.forSingleton(key, def.type(), def.constructor(), qualifier));
      }
      for (FactoryDef factory : wiringExt.factories().values()) {
        String factoryKey = factory.type().getQualifiedName().toString();
        producersByKey.put(
            factoryKey, Producer.forFactory(factoryKey, factory.type(), factory.constructor()));
        for (ExecutableElement beanMethod : factory.beanMethods()) {
          String methodKey = factoryKey + "#" + beanMethod.getSimpleName();
          String qualifier =
              QualifierSupport.readQualifier(beanMethod, env, () -> hasErrors = true);
          producersByKey.put(
              methodKey, Producer.forBeanMethod(methodKey, factoryKey, beanMethod, qualifier));
        }
      }
    }
    requiredBeans.stream()
        .sorted(Comparator.comparing(t -> t.getQualifiedName().toString()))
        .forEach(this::registerRequiredBean);
  }

  private void registerRequiredBean(TypeElement beanType) {
    String key = beanType.getQualifiedName().toString();
    if (producersByKey.containsKey(key)) {
      return;
    }
    Optional<ExecutableElement> ctor = BeanConstructorResolver.resolve(beanType, env, false);
    if (ctor.isEmpty()) {
      hasErrors = true;
      return;
    }
    producersByKey.put(key, Producer.forComponent(key, beanType, ctor.get()));
  }

  private void visit(String key) {
    if (visited.contains(key)) {
      return;
    }
    if (!visiting.add(key)) {
      reportCycle(key);
      return;
    }
    Producer producer = producersByKey.get(key);
    if (producer == null) {
      return;
    }
    if (producer.factoryKey() != null) {
      visit(producer.factoryKey());
    }
    List<ResolvedArg> resolvedArgs = resolveParameters(producer);
    visiting.remove(key);
    visited.add(key);

    if (!hasErrors) {
      emitNode(producer, resolvedArgs);
    }
  }

  private List<ResolvedArg> resolveParameters(Producer producer) {
    List<ResolvedArg> args = new ArrayList<>();
    for (VariableElement param : producer.executable().getParameters()) {
      args.add(resolveParam(producer, param));
    }
    return args;
  }

  private ResolvedArg resolveParam(Producer consumer, VariableElement param) {
    TypeMirror paramType = param.asType();
    if (ConfigCodegen.CONFIG_CLASS.toString().equals(paramType.toString())) {
      needsConfig = true;
      return ResolvedArg.direct(CodeBlock.of("$L", BeanWiringPlan.STARTUP_CONFIG_VAR));
    }
    if (param.getAnnotation(Value.class) != null) {
      needsConfig = true;
      return ResolvedArg.valueParam(param, param.getAnnotation(Value.class));
    }
    if (ConfigCodegen.isConfigRecordParam(param)) {
      needsConfig = true;
      return ResolvedArg.configRecord(param);
    }
    Optional<Producer> match = findMatchingProducer(param, consumer.sourceElement());
    if (match.isEmpty()) {
      return ResolvedArg.direct(CodeBlock.of("null"));
    }
    Producer target = match.get();
    consumerExpectedTypes
        .computeIfAbsent(target.key(), k -> new LinkedHashSet<>())
        .add(TypeName.get(paramType).withoutAnnotations());
    visit(target.key());
    WiredBean wired = plannedByKey.get(target.key());
    if (wired == null) {
      return ResolvedArg.direct(CodeBlock.of("null"));
    }
    return ResolvedArg.beanRef(wired.varName(), TypeName.get(paramType).withoutAnnotations());
  }

  private Optional<Producer> findMatchingProducer(VariableElement param, Element owner) {
    boolean[] badQualifier = new boolean[1];
    String requiredQualifier =
        QualifierSupport.readQualifier(param, env, () -> badQualifier[0] = true);
    if (badQualifier[0]) {
      hasErrors = true;
      return Optional.empty();
    }
    TypeMirror targetType = param.asType();
    List<Producer> matches = collectTypeMatches(targetType, requiredQualifier);
    if (matches.size() == 1) {
      return Optional.of(matches.getFirst());
    }
    if (requiredQualifier == null && matches.size() > 1) {
      List<Producer> unqualified =
          matches.stream().filter(candidate -> candidate.qualifier() == null).toList();
      if (unqualified.size() == 1) {
        return Optional.of(unqualified.getFirst());
      }
    }
    reportMatchError(param, owner, targetType, requiredQualifier, matches);
    hasErrors = true;
    return Optional.empty();
  }

  private List<Producer> collectTypeMatches(
      TypeMirror targetType, @org.jspecify.annotations.Nullable String requiredQualifier) {
    List<Producer> exact = new ArrayList<>();
    List<Producer> assignable = new ArrayList<>();
    for (Producer candidate : producersByKey.values()) {
      if (!candidate.exposedToInjection()) {
        continue;
      }
      if (requiredQualifier != null && !requiredQualifier.equals(candidate.qualifier())) {
        continue;
      }
      if (types.isSameType(candidate.producedType(), targetType)) {
        exact.add(candidate);
      } else if (types.isAssignable(candidate.producedType(), targetType)) {
        assignable.add(candidate);
      }
    }
    return !exact.isEmpty() ? exact : assignable;
  }

  private void reportMatchError(
      VariableElement param,
      Element owner,
      TypeMirror targetType,
      @org.jspecify.annotations.Nullable String requiredQualifier,
      List<Producer> matches) {
    String qualifierNote =
        requiredQualifier != null ? " with @Named(\"" + requiredQualifier + "\")" : "";
    if (matches.isEmpty()) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "Unsupported constructor parameter '"
                  + param.getSimpleName()
                  + "' of type "
                  + targetType
                  + qualifierNote
                  + " in "
                  + owner.getSimpleName()
                  + " (no matching @Singleton or @Bean found)",
              param);
    } else {
      String names = matches.stream().map(Producer::key).reduce((a, b) -> a + ", " + b).orElse("");
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "Ambiguous bean candidates for parameter '"
                  + param.getSimpleName()
                  + "' of type "
                  + targetType
                  + qualifierNote
                  + ": "
                  + names,
              param);
    }
  }

  private void emitNode(Producer producer, List<ResolvedArg> args) {
    String varName = "bean" + varCounter++;
    List<CodeBlock> prep = new ArrayList<>();
    List<CodeBlock> argExprs = new ArrayList<>();
    int argIdx = 0;
    for (ResolvedArg arg : args) {
      if (arg.kind() == ArgKind.VALUE_PARAM) {
        String temp = varName + "Arg" + argIdx++;
        CodeBlock.Builder stmt = CodeBlock.builder();
        ConfigCodegen.emitValueInjection(
            stmt,
            temp,
            BeanWiringPlan.STARTUP_CONFIG_VAR,
            java.util.Objects.requireNonNull(arg.param()),
            java.util.Objects.requireNonNull(arg.valueAnn()),
            env);
        prep.add(stmt.build());
        argExprs.add(CodeBlock.of("$L", temp));
      } else if (arg.kind() == ArgKind.CONFIG_RECORD) {
        String temp = varName + "Arg" + argIdx++;
        CodeBlock.Builder stmt = CodeBlock.builder();
        ConfigCodegen.emitRecordRead(
            stmt,
            temp,
            BeanWiringPlan.STARTUP_CONFIG_VAR,
            java.util.Objects.requireNonNull(arg.param()),
            env);
        prep.add(stmt.build());
        argExprs.add(CodeBlock.of("$L", temp));
      } else {
        argExprs.add(java.util.Objects.requireNonNull(arg.expr()));
      }
    }

    CodeBlock creation = buildCreationExpression(producer, argExprs);
    LifecycleKind lifecycle =
        producer.exposedToInjection()
            ? detectLifecycle(producer.producedType())
            : LifecycleKind.NONE;
    TypeName rawType = TypeName.get(types.erasure(producer.producedType())).withoutAnnotations();
    TypeName declaredType = TypeName.get(producer.producedType()).withoutAnnotations();
    List<TypeName> overrideKeys = collectOverrideKeys(producer.producedType(), rawType);
    plannedByKey.put(
        producer.key(),
        new WiredBean(
            varName,
            declaredType,
            producer.producedType(),
            overrideKeys,
            lifecycle,
            prep,
            creation));
    if (producer.typeElement() != null) {
      varByQualifiedType.put(producer.typeElement().getQualifiedName().toString(), varName);
    }
  }

  private CodeBlock buildCreationExpression(Producer producer, List<CodeBlock> argExprs) {
    CodeBlock.Builder expr = CodeBlock.builder();
    if (producer.factoryKey() == null) {
      expr.add("new $T(", ClassName.get(java.util.Objects.requireNonNull(producer.typeElement())));
    } else {
      WiredBean factoryBean =
          java.util.Objects.requireNonNull(plannedByKey.get(producer.factoryKey()));
      if (producer.executable().getModifiers().contains(Modifier.STATIC)) {
        Element enclosing =
            java.util.Objects.requireNonNull(producer.executable().getEnclosingElement());
        expr.add("$T.$L(", TypeName.get(enclosing.asType()), producer.executable().getSimpleName());
      } else {
        expr.add("$L.$L(", factoryBean.varName(), producer.executable().getSimpleName());
      }
    }
    for (int i = 0; i < argExprs.size(); i++) {
      if (i > 0) {
        expr.add(", ");
      }
      expr.add(argExprs.get(i));
    }
    return expr.add(")").build();
  }

  private List<WiredBean> finalizeTestTypes() {
    List<WiredBean> result = new ArrayList<>(plannedByKey.size());
    for (var entry : plannedByKey.entrySet()) {
      WiredBean node = entry.getValue();
      Set<TypeName> expected = consumerExpectedTypes.getOrDefault(entry.getKey(), Set.of());
      TypeName testType = node.declaredTestType();
      List<TypeName> keys = new ArrayList<>(node.overrideKeys());
      for (TypeName t : expected) {
        TypeName rawKey = t instanceof ParameterizedTypeName ptn ? ptn.rawType() : t;
        if (!keys.contains(rawKey)) {
          keys.add(rawKey);
        }
      }
      if (expected.size() == 1) {
        testType = expected.iterator().next();
      }
      result.add(
          new WiredBean(
              node.varName(),
              testType,
              node.primaryType(),
              List.copyOf(keys),
              node.lifecycleKind(),
              node.paramPrepStatements(),
              node.creationExpression()));
    }
    return result;
  }

  private List<TypeName> collectOverrideKeys(TypeMirror producedType, TypeName primary) {
    List<TypeName> keys = new ArrayList<>();
    keys.add(primary);
    if (producedType instanceof DeclaredType dt && dt.asElement() instanceof TypeElement te) {
      for (TypeMirror iface : te.getInterfaces()) {
        TypeName ifaceName = TypeName.get(types.erasure(iface)).withoutAnnotations();
        String str = ifaceName.toString();
        if (!LIFECYCLE_COMPONENT.equals(str)
            && !AUTO_CLOSEABLE.equals(str)
            && !keys.contains(ifaceName)) {
          keys.add(ifaceName);
        }
      }
    }
    return keys;
  }

  private LifecycleKind detectLifecycle(TypeMirror type) {
    if (lifecycleType != null && types.isAssignable(type, lifecycleType)) {
      return LifecycleKind.LIFECYCLE_COMPONENT;
    }
    if (closeableType != null && types.isAssignable(type, closeableType)) {
      return LifecycleKind.AUTO_CLOSEABLE;
    }
    return LifecycleKind.NONE;
  }

  private void reportCycle(String repeatedKey) {
    List<String> cycle = new ArrayList<>(visiting);
    int idx = cycle.indexOf(repeatedKey);
    List<String> path = new ArrayList<>(cycle.subList(Math.max(idx, 0), cycle.size()));
    path.add(repeatedKey);
    Producer producer = java.util.Objects.requireNonNull(producersByKey.get(repeatedKey));
    env.getMessager()
        .printMessage(
            Diagnostic.Kind.ERROR,
            "Circular dependency detected: " + String.join(" -> ", path),
            producer.sourceElement());
    hasErrors = true;
  }

  private enum ArgKind {
    DIRECT,
    VALUE_PARAM,
    CONFIG_RECORD,
    BEAN_REF
  }

  private record ResolvedArg(
      ArgKind kind,
      @org.jspecify.annotations.Nullable CodeBlock expr,
      @org.jspecify.annotations.Nullable VariableElement param,
      @org.jspecify.annotations.Nullable Value valueAnn,
      @org.jspecify.annotations.Nullable TypeName expectedType) {

    static ResolvedArg direct(CodeBlock expr) {
      return new ResolvedArg(ArgKind.DIRECT, expr, null, null, null);
    }

    static ResolvedArg valueParam(VariableElement param, Value ann) {
      return new ResolvedArg(ArgKind.VALUE_PARAM, null, param, ann, null);
    }

    static ResolvedArg configRecord(VariableElement param) {
      return new ResolvedArg(ArgKind.CONFIG_RECORD, null, param, null, null);
    }

    static ResolvedArg beanRef(String varName, TypeName expectedType) {
      return new ResolvedArg(
          ArgKind.BEAN_REF, CodeBlock.of("$L", varName), null, null, expectedType);
    }
  }

  private record Producer(
      String key,
      @org.jspecify.annotations.Nullable TypeElement typeElement,
      @org.jspecify.annotations.Nullable String factoryKey,
      ExecutableElement executable,
      TypeMirror producedType,
      boolean exposedToInjection,
      @org.jspecify.annotations.Nullable String qualifier) {

    static Producer forSingleton(
        String key,
        TypeElement type,
        ExecutableElement ctor,
        @org.jspecify.annotations.Nullable String qualifier) {
      return new Producer(key, type, null, ctor, type.asType(), true, qualifier);
    }

    static Producer forFactory(String key, TypeElement type, ExecutableElement ctor) {
      return new Producer(key, type, null, ctor, type.asType(), false, null);
    }

    static Producer forBeanMethod(
        String key,
        String factoryKey,
        ExecutableElement method,
        @org.jspecify.annotations.Nullable String qualifier) {
      return new Producer(key, null, factoryKey, method, method.getReturnType(), true, qualifier);
    }

    static Producer forComponent(String key, TypeElement type, ExecutableElement ctor) {
      return new Producer(key, type, null, ctor, type.asType(), false, null);
    }

    Element sourceElement() {
      return typeElement != null ? typeElement : executable;
    }
  }
}
