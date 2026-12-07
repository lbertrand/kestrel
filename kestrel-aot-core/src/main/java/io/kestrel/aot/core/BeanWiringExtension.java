package io.kestrel.aot.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Bean;
import io.kestrel.aot.annotations.Factory;
import io.kestrel.aot.annotations.Inject;
import io.kestrel.aot.annotations.Named;
import io.kestrel.aot.annotations.Singleton;

import com.google.auto.service.AutoService;

/**
 * AOT extension collecting {@link Singleton}, {@link Factory}, and {@link Bean} definitions for
 * compile-time flat wiring in {@code *_AotApplication}.
 */
@AutoService(KestrelAotExtension.class)
public class BeanWiringExtension implements KestrelAotExtension {

  private @org.jspecify.annotations.Nullable ProcessingEnvironment processingEnv;
  private final Set<String> analyzedSingletons = new HashSet<>();
  private final Set<String> analyzedFactories = new HashSet<>();
  private final Set<String> analyzedBeanMethods = new HashSet<>();
  private final Map<String, SingletonDef> singletons = new LinkedHashMap<>();
  private final Map<String, FactoryDef> factories = new LinkedHashMap<>();
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  private ProcessingEnvironment requireEnv() {
    return java.util.Objects.requireNonNull(processingEnv);
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        Singleton.class.getName(),
        Factory.class.getName(),
        Bean.class.getName(),
        Inject.class.getName(),
        Named.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(Singleton.class)) {
      if (element instanceof TypeElement type
          && analyzedSingletons.add(type.getQualifiedName().toString())) {
        analyzeSingleton(type);
      }
    }
    for (Element element : roundEnv.getElementsAnnotatedWith(Factory.class)) {
      if (element instanceof TypeElement type
          && analyzedFactories.add(type.getQualifiedName().toString())) {
        analyzeFactory(type);
      }
    }
    for (Element element : roundEnv.getElementsAnnotatedWith(Bean.class)) {
      if (element instanceof ExecutableElement method) {
        analyzeBeanMethod(method);
      }
    }
  }

  @Override
  public void generate() throws IOException {}

  @Override
  public boolean hasErrors() {
    return hasErrors;
  }

  boolean hasDefinitions() {
    return !singletons.isEmpty() || !factories.isEmpty();
  }

  Map<String, SingletonDef> singletons() {
    return singletons;
  }

  Map<String, FactoryDef> factories() {
    return factories;
  }

  private void analyzeSingleton(TypeElement type) {
    if (!BeanConstructorResolver.validateConcreteType(type, "@Singleton", requireEnv())) {
      hasErrors = true;
      return;
    }
    Optional<ExecutableElement> ctor = BeanConstructorResolver.resolve(type, requireEnv(), false);
    if (ctor.isEmpty()) {
      hasErrors = true;
      return;
    }
    QualifierSupport.readQualifier(type, requireEnv(), () -> hasErrors = true);
    singletons.put(type.getQualifiedName().toString(), new SingletonDef(type, ctor.get()));
  }

  private void analyzeFactory(TypeElement type) {
    if (!BeanConstructorResolver.validateConcreteType(type, "@Factory", requireEnv())) {
      hasErrors = true;
      return;
    }
    Optional<ExecutableElement> ctor = BeanConstructorResolver.resolve(type, requireEnv(), false);
    if (ctor.isEmpty()) {
      hasErrors = true;
      return;
    }
    factories.put(
        type.getQualifiedName().toString(), new FactoryDef(type, ctor.get(), new ArrayList<>()));
  }

  private void analyzeBeanMethod(ExecutableElement method) {
    Element enclosing = method.getEnclosingElement();
    if (!(enclosing instanceof TypeElement owner) || owner.getAnnotation(Factory.class) == null) {
      requireEnv()
          .getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "@Bean method must be declared inside a @Factory class: " + method.getSimpleName(),
              method);
      hasErrors = true;
      return;
    }
    String key =
        owner.getQualifiedName()
            + "#"
            + io.kestrel.aot.support.ElementSupport.methodSignatureKey(
                method, requireEnv().getTypeUtils());
    if (!analyzedBeanMethods.add(key)) {
      return;
    }
    if (method.getModifiers().contains(Modifier.PRIVATE)
        || method.getModifiers().contains(Modifier.ABSTRACT)) {
      requireEnv()
          .getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "@Bean method must not be private or abstract: " + key,
              method);
      hasErrors = true;
      return;
    }
    TypeKind returnKind = method.getReturnType().getKind();
    if (returnKind == TypeKind.VOID || returnKind.isPrimitive()) {
      requireEnv()
          .getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "@Bean method must return a non-void reference type: " + key,
              method);
      hasErrors = true;
      return;
    }
    QualifierSupport.readQualifier(method, requireEnv(), () -> hasErrors = true);
    FactoryDef factory = factories.get(owner.getQualifiedName().toString());
    if (factory != null) {
      factory.beanMethods().add(method);
    }
  }

  record SingletonDef(TypeElement type, ExecutableElement constructor) {}

  record FactoryDef(
      TypeElement type, ExecutableElement constructor, List<ExecutableElement> beanMethods) {}
}
