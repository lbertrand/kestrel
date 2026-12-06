package io.kestrel.aot.features.ratelimit;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.tools.Diagnostic;

import io.kestrel.aot.ratelimit.RateLimit;
import io.kestrel.aot.support.DurationSupport;

import org.jspecify.annotations.Nullable;

/** Shared compile-time validator for {@link RateLimit} annotation attributes. */
final class RateLimitValidator {

  private RateLimitValidator() {}

  static boolean isValid(RateLimit ann) {
    return validate(ann, null, null);
  }

  static boolean validateAndReport(RateLimit ann, Element element, ProcessingEnvironment env) {
    return validate(ann, element, env);
  }

  private static boolean validate(
      RateLimit ann, @Nullable Element element, @Nullable ProcessingEnvironment env) {
    boolean ok = true;
    if (ann.requests() < 1) {
      report(element, env, "@RateLimit requests must be >= 1, got " + ann.requests());
      ok = false;
    }
    if (ann.burst() < 0) {
      report(element, env, "@RateLimit burst must be >= 0, got " + ann.burst());
      ok = false;
    }
    try {
      DurationSupport.parsePositiveMillis(ann.per(), "@RateLimit per");
    } catch (IllegalArgumentException ignored) {
      report(
          element,
          env,
          "@RateLimit per must be a positive ISO-8601 duration (>= 1ms), got '" + ann.per() + "'");
      ok = false;
    }
    if (ann.key() == RateLimit.Key.HEADER && ann.header().isBlank()) {
      report(element, env, "@RateLimit with key = Key.HEADER requires a non-blank header name");
      ok = false;
    }
    return ok;
  }

  private static void report(
      @Nullable Element element, @Nullable ProcessingEnvironment env, String message) {
    if (element != null && env != null) {
      env.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
    }
  }
}
