package io.kestrel.aot.support;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;

import org.jspecify.annotations.Nullable;

/** Shared {@link AnnotationMirror} lookup, attribute-reading, and repeatable extraction helpers. */
public final class AnnotationMirrors {

  private AnnotationMirrors() {}

  /** Finds an {@link AnnotationMirror} with the exact qualified name on {@code element}. */
  public static @Nullable AnnotationMirror findMirror(Element element, String annotationFqn) {
    for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
      if (mirror.getAnnotationType().asElement() instanceof TypeElement te
          && te.getQualifiedName().contentEquals(annotationFqn)) {
        return mirror;
      }
    }
    return null;
  }

  /** Returns whether {@code element} carries an annotation with {@code annotationFqn}. */
  public static boolean hasAnnotation(Element element, String annotationFqn) {
    return findMirror(element, annotationFqn) != null;
  }

  /** Returns whether {@code element} carries any annotation in {@code annotationFqns}. */
  public static boolean hasAnyAnnotation(Element element, String... annotationFqns) {
    for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
      if (mirror.getAnnotationType().asElement() instanceof TypeElement te) {
        String fqn = te.getQualifiedName().toString();
        for (String candidate : annotationFqns) {
          if (fqn.equals(candidate)) {
            return true;
          }
        }
      }
    }
    return false;
  }

  /**
   * Extracts single and repeatable-container {@link AnnotationMirror}s for {@code singleFqn} /
   * {@code containerFqn}.
   */
  public static List<AnnotationMirror> extractRepeatableMirrors(
      Element element, String singleFqn, String containerFqn) {
    List<AnnotationMirror> mirrors = new ArrayList<>();
    for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
      if (!(mirror.getAnnotationType().asElement() instanceof TypeElement te)) {
        continue;
      }
      if (te.getQualifiedName().contentEquals(singleFqn)) {
        mirrors.add(mirror);
      } else if (te.getQualifiedName().contentEquals(containerFqn)) {
        extractContainerValues(mirror, mirrors);
      }
    }
    return mirrors;
  }

  /** Reads annotation attribute values keyed by attribute name, including defaults. */
  public static Map<String, AnnotationValue> readValuesWithDefaults(
      AnnotationMirror mirror, Elements elements) {
    Map<String, AnnotationValue> values = new LinkedHashMap<>();
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry :
        elements.getElementValuesWithDefaults(mirror).entrySet()) {
      values.put(entry.getKey().getSimpleName().toString(), entry.getValue());
    }
    return values;
  }

  /** Reads a string attribute from an annotation value map, or {@code defaultValue} if absent. */
  public static @Nullable String readString(
      Map<String, AnnotationValue> values, String key, @Nullable String defaultValue) {
    AnnotationValue val = values.get(key);
    return val != null && val.getValue() instanceof String s ? s : defaultValue;
  }

  /** Reads an int attribute from an annotation value map, or {@code defaultValue} if absent. */
  public static int readInt(Map<String, AnnotationValue> values, String key, int defaultValue) {
    AnnotationValue val = values.get(key);
    return val != null && val.getValue() instanceof Number n ? n.intValue() : defaultValue;
  }

  /** Reads a long attribute from an annotation value map, or {@code defaultValue} if absent. */
  public static long readLong(Map<String, AnnotationValue> values, String key, long defaultValue) {
    AnnotationValue val = values.get(key);
    return val != null && val.getValue() instanceof Number n ? n.longValue() : defaultValue;
  }

  /** Reads a boolean attribute from an annotation value map, or {@code defaultValue} if absent. */
  public static boolean readBoolean(
      Map<String, AnnotationValue> values, String key, boolean defaultValue) {
    AnnotationValue val = values.get(key);
    return (val != null && val.getValue() instanceof Boolean b) ? b : defaultValue;
  }

  /** Returns whether {@code mirror}'s annotation type is meta-annotated with {@code markerFqn}. */
  public static boolean isMetaAnnotatedWith(AnnotationMirror mirror, String markerFqn) {
    return mirror.getAnnotationType().asElement() instanceof TypeElement te
        && hasAnnotation(te, markerFqn);
  }

  private static void extractContainerValues(
      AnnotationMirror container, List<AnnotationMirror> target) {
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry :
        container.getElementValues().entrySet()) {
      if (!entry.getKey().getSimpleName().contentEquals("value")) {
        continue;
      }
      if (entry.getValue().getValue() instanceof List<?> items) {
        for (Object item : items) {
          if (item instanceof AnnotationValue av && av.getValue() instanceof AnnotationMirror m) {
            target.add(m);
          }
        }
      }
    }
  }
}
