package io.kestrel.aot.support;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Kestrel;

import org.jspecify.annotations.Nullable;

/**
 * Shared base class for {@link KestrelAotExtension} implementations, eliminating boilerplate around
 * {@link ProcessingEnvironment} storage, error tracking, {@code @Kestrel} detection, and cached
 * {@link TypeElement} lookups.
 */
public abstract class AbstractKestrelAotExtension implements KestrelAotExtension {

  protected @Nullable ProcessingEnvironment processingEnv;
  private boolean hasErrors;
  private boolean hasKestrelApp;
  private final Map<String, @Nullable TypeElement> typeElementCache = new HashMap<>();

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = Objects.requireNonNull(processingEnv, "processingEnv must not be null");
  }

  /** Returns the active {@link ProcessingEnvironment}, throwing if {@link #init} was not called. */
  protected final ProcessingEnvironment requireEnv() {
    if (processingEnv == null) {
      throw new IllegalStateException(
          getClass().getSimpleName() + " has not been initialized with ProcessingEnvironment");
    }
    return processingEnv;
  }

  /** Tracks whether any {@code @Kestrel}-annotated application class exists in {@code roundEnv}. */
  protected final void trackApplication(RoundEnvironment roundEnv) {
    if (!roundEnv.getElementsAnnotatedWith(Kestrel.class).isEmpty()) {
      hasKestrelApp = true;
    }
  }

  /** Returns whether a {@code @Kestrel} application was discovered in any round. */
  protected final boolean hasApplication() {
    return hasKestrelApp;
  }

  /** Records a compile error bound to {@code element} and marks {@link #hasErrors()}. */
  protected final void error(Element element, String message) {
    hasErrors = true;
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  /** Records an unbound compile error and marks {@link #hasErrors()}. */
  protected final void error(String message) {
    hasErrors = true;
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message);
  }

  /** Marks this extension as having encountered compile-time errors. */
  protected final void markError() {
    hasErrors = true;
  }

  @Override
  public boolean hasErrors() {
    return hasErrors;
  }

  /**
   * Looks up and caches a {@link TypeElement} by fully qualified name, returning {@code null} if
   * absent.
   */
  protected final @Nullable TypeElement findTypeElement(String qualifiedName) {
    if (typeElementCache.containsKey(qualifiedName)) {
      return typeElementCache.get(qualifiedName);
    }
    TypeElement resolved = requireEnv().getElementUtils().getTypeElement(qualifiedName);
    typeElementCache.put(qualifiedName, resolved);
    return resolved;
  }
}
