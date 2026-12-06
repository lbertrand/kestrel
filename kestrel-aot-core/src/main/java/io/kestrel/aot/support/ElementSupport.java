package io.kestrel.aot.support;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.annotation.processing.Generated;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;

import com.palantir.javapoet.AnnotationSpec;

/** Shared {@link Element}, {@link TypeMirror}, and JavaPoet naming helpers for AOT extensions. */
public final class ElementSupport {

  private static final String GENERATED_PROCESSOR_NAME = "io.kestrel.aot";
  private static final String OPTIONAL_FQN = "java.util.Optional";

  private ElementSupport() {}

  /**
   * Builds an overload-safe deduplication key ({@code ownerFqn#method(erasedParamTypes)}) for
   * {@code method}.
   */
  public static String methodSignatureKey(ExecutableElement method, Types types) {
    String owner =
        method.getEnclosingElement() instanceof TypeElement te
            ? te.getQualifiedName().toString()
            : String.valueOf(method.getEnclosingElement());
    StringBuilder sb = new StringBuilder(owner.length() + 32);
    sb.append(owner).append('#').append(method.getSimpleName()).append('(');
    List<? extends VariableElement> params = method.getParameters();
    for (int i = 0; i < params.size(); i++) {
      if (i > 0) {
        sb.append(',');
      }
      sb.append(types.erasure(params.get(i).asType()).toString());
    }
    sb.append(')');
    return sb.toString();
  }

  /**
   * Builds a collision-free generated simple class name for top-level or nested {@code type} (e.g.
   * {@code Outer_Inner_Suffix}).
   */
  public static String enclosingSafeName(TypeElement type, String suffix) {
    List<String> segments = new ArrayList<>();
    Element current = type;
    while (current instanceof TypeElement te) {
      segments.add(te.getSimpleName().toString());
      current = te.getEnclosingElement();
    }
    Collections.reverse(segments);
    return String.join("_", segments) + suffix;
  }

  /**
   * Returns whether {@code type} is a {@link DeclaredType} with exact qualified name {@code fqn}.
   */
  public static boolean isType(TypeMirror type, String qualifiedName) {
    return type.getKind() == TypeKind.DECLARED
        && type instanceof DeclaredType dt
        && dt.asElement() instanceof TypeElement te
        && te.getQualifiedName().contentEquals(qualifiedName);
  }

  /** Returns whether {@code type} is {@code java.util.Optional<T>} (with a type argument). */
  public static boolean isOptional(TypeMirror type) {
    return isType(type, OPTIONAL_FQN)
        && type instanceof DeclaredType dt
        && !dt.getTypeArguments().isEmpty();
  }

  /** Returns whether {@code type} is a raw {@code java.util.Optional} with no type arguments. */
  public static boolean isRawOptional(TypeMirror type) {
    return isType(type, OPTIONAL_FQN)
        && type instanceof DeclaredType dt
        && dt.getTypeArguments().isEmpty();
  }

  /** Unwraps {@code Optional<T>} to {@code T}, or returns {@code type} unchanged otherwise. */
  public static TypeMirror unwrapOptional(TypeMirror type) {
    if (isOptional(type) && type instanceof DeclaredType dt) {
      return dt.getTypeArguments().getFirst();
    }
    return type;
  }

  /** Returns the standard {@link Generated} annotation marking Kestrel AOT-generated classes. */
  public static AnnotationSpec generatedAnnotation() {
    return AnnotationSpec.builder(Generated.class)
        .addMember("value", "$S", GENERATED_PROCESSOR_NAME)
        .build();
  }
}
