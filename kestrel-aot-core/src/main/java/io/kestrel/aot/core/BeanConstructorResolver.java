package io.kestrel.aot.core;

import java.util.List;
import java.util.Optional;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Inject;

/** Resolves and validates constructors for AOT-wired beans, controllers, and handlers. */
final class BeanConstructorResolver {

  private BeanConstructorResolver() {}

  static boolean validateConcreteType(
      TypeElement type, String contextLabel, ProcessingEnvironment env) {
    if (type.getKind() != ElementKind.CLASS
        || type.getModifiers().contains(Modifier.ABSTRACT)
        || type.getModifiers().contains(Modifier.PRIVATE)) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              contextLabel + " must be a concrete non-private class: " + type.getQualifiedName(),
              type);
      return false;
    }
    if (type.getNestingKind().isNested() && !type.getModifiers().contains(Modifier.STATIC)) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              contextLabel + " nested class must be static: " + type.getQualifiedName(),
              type);
      return false;
    }
    return true;
  }

  static Optional<ExecutableElement> resolve(
      TypeElement type, ProcessingEnvironment env, boolean controllerMode) {
    List<ExecutableElement> allCtors =
        type.getEnclosedElements().stream()
            .filter(e -> e.getKind() == ElementKind.CONSTRUCTOR)
            .map(ExecutableElement.class::cast)
            .toList();

    List<ExecutableElement> injectCtors =
        allCtors.stream().filter(c -> c.getAnnotation(Inject.class) != null).toList();
    if (injectCtors.size() > 1) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "Multiple @Inject constructors in " + type.getQualifiedName(),
              injectCtors.get(1));
      return Optional.empty();
    }
    if (injectCtors.size() == 1) {
      ExecutableElement chosen = injectCtors.getFirst();
      if (chosen.getModifiers().contains(Modifier.PRIVATE)) {
        env.getMessager()
            .printMessage(
                Diagnostic.Kind.ERROR,
                "@Inject constructor must not be private in " + type.getQualifiedName(),
                chosen);
        return Optional.empty();
      }
      return Optional.of(chosen);
    }
    return pickWithoutInject(type, allCtors, env, controllerMode);
  }

  private static Optional<ExecutableElement> pickWithoutInject(
      TypeElement type,
      List<ExecutableElement> allCtors,
      ProcessingEnvironment env,
      boolean controllerMode) {
    if (controllerMode) {
      return pickControllerConstructor(type, allCtors, env);
    }
    List<ExecutableElement> accessible =
        allCtors.stream().filter(c -> !c.getModifiers().contains(Modifier.PRIVATE)).toList();
    if (accessible.isEmpty()) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "Bean must declare an accessible constructor: " + type.getQualifiedName(),
              type);
      return Optional.empty();
    }
    if (accessible.size() == 1) {
      return Optional.of(accessible.getFirst());
    }
    List<ExecutableElement> parameterized =
        accessible.stream().filter(c -> !c.getParameters().isEmpty()).toList();
    if (parameterized.size() == 1) {
      return Optional.of(parameterized.getFirst());
    }
    env.getMessager()
        .printMessage(
            Diagnostic.Kind.ERROR,
            "Ambiguous constructors in " + type.getQualifiedName() + " (annotate one with @Inject)",
            type);
    return Optional.empty();
  }

  private static Optional<ExecutableElement> pickControllerConstructor(
      TypeElement controller, List<ExecutableElement> allCtors, ProcessingEnvironment env) {
    List<ExecutableElement> publicCtors =
        allCtors.stream().filter(c -> c.getModifiers().contains(Modifier.PUBLIC)).toList();
    if (publicCtors.isEmpty()) {
      Optional<ExecutableElement> fallbackNoArg =
          allCtors.stream()
              .filter(
                  c -> c.getParameters().isEmpty() && !c.getModifiers().contains(Modifier.PRIVATE))
              .findFirst();
      if (fallbackNoArg.isPresent()) {
        return fallbackNoArg;
      }
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "Controller must declare a public constructor: " + controller.getQualifiedName(),
              controller);
      return Optional.empty();
    }
    if (publicCtors.size() == 1) {
      return Optional.of(publicCtors.getFirst());
    }
    List<ExecutableElement> parameterized =
        publicCtors.stream().filter(c -> !c.getParameters().isEmpty()).toList();
    if (parameterized.size() == 1) {
      return Optional.of(parameterized.getFirst());
    }
    env.getMessager()
        .printMessage(
            Diagnostic.Kind.ERROR,
            "Ambiguous public constructors in controller: " + controller.getQualifiedName(),
            controller);
    return Optional.empty();
  }
}
