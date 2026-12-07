package io.kestrel.aot.core;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Named;

import org.jspecify.annotations.Nullable;

/** Helper for reading and validating compile-time {@link Named} bean qualifiers. */
final class QualifierSupport {

  private QualifierSupport() {}

  static @Nullable String readQualifier(
      Element element, ProcessingEnvironment env, Runnable onError) {
    Named named = element.getAnnotation(Named.class);
    if (named == null) {
      return null;
    }
    String value = named.value().trim();
    if (value.isEmpty()) {
      env.getMessager()
          .printMessage(Diagnostic.Kind.ERROR, "@Named qualifier must not be blank", element);
      onError.run();
      return null;
    }
    return value;
  }
}
