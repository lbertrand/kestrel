package io.kestrel.aot.features.jdbc;

import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.MediaMarker;

/**
 * Validates that {@code @MediaMarker} API DTOs never cross into {@code @Repository} signatures or
 * {@code RowMapper<T>} declarations.
 */
final class JdbcBoundaryValidator {

  private static final String ROW_MAPPER_FQN = "io.kestrel.jdbc.RowMapper";

  private JdbcBoundaryValidator() {}

  static Optional<String> findMediaMarkerName(TypeElement type) {
    for (AnnotationMirror mirror : type.getAnnotationMirrors()) {
      Element annElement = mirror.getAnnotationType().asElement();
      if (annElement.getAnnotation(MediaMarker.class) != null) {
        return Optional.of(annElement.getSimpleName().toString());
      }
    }
    return Optional.empty();
  }

  static boolean hasMediaMarker(TypeElement type) {
    return findMediaMarkerName(type).isPresent();
  }

  static boolean validateNoMediaTypes(
      TypeMirror mirror, Element anchor, String context, ProcessingEnvironment env) {
    if (mirror instanceof ArrayType at) {
      return validateNoMediaTypes(at.getComponentType(), anchor, context, env);
    }
    if (!(mirror instanceof DeclaredType dt) || !(dt.asElement() instanceof TypeElement te)) {
      return true;
    }
    Optional<String> mediaAnn = findMediaMarkerName(te);
    if (mediaAnn.isPresent()) {
      env.getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              context
                  + " cannot use @"
                  + mediaAnn.get()
                  + " media type '"
                  + te.getSimpleName()
                  + "'; keep database models and API DTOs separate",
              anchor);
      return false;
    }
    boolean ok = true;
    for (TypeMirror typeArg : dt.getTypeArguments()) {
      if (!validateNoMediaTypes(typeArg, anchor, context, env)) {
        ok = false;
      }
    }
    return ok;
  }

  static boolean validateRowMapperDeclarations(
      RoundEnvironment roundEnv, Set<String> checkedTypes, ProcessingEnvironment env) {
    if (env.getElementUtils().getTypeElement(ROW_MAPPER_FQN) == null) {
      return true;
    }
    boolean ok = true;
    for (Element root : roundEnv.getRootElements()) {
      if (root instanceof TypeElement te && !checkTypeDeclarations(te, checkedTypes, env)) {
        ok = false;
      }
    }
    return ok;
  }

  private static boolean checkTypeDeclarations(
      TypeElement type, Set<String> checkedTypes, ProcessingEnvironment env) {
    boolean ok = true;
    String fqcn = type.getQualifiedName().toString();
    if (checkedTypes.add(fqcn)) {
      for (Element enclosed : type.getEnclosedElements()) {
        if (!checkMemberDeclaration(enclosed, env)) {
          ok = false;
        }
      }
    }
    for (Element enclosed : type.getEnclosedElements()) {
      if (enclosed instanceof TypeElement nested
          && !checkTypeDeclarations(nested, checkedTypes, env)) {
        ok = false;
      }
    }
    return ok;
  }

  private static boolean checkMemberDeclaration(Element member, ProcessingEnvironment env) {
    if (member instanceof VariableElement field) {
      return checkRowMapperMirror(field.asType(), field, env);
    }
    if (member instanceof ExecutableElement method) {
      boolean ok = checkRowMapperMirror(method.getReturnType(), method, env);
      for (VariableElement param : method.getParameters()) {
        if (!checkRowMapperMirror(param.asType(), param, env)) {
          ok = false;
        }
      }
      return ok;
    }
    return true;
  }

  private static boolean checkRowMapperMirror(
      TypeMirror mirror, Element anchor, ProcessingEnvironment env) {
    if (!(mirror instanceof DeclaredType dt) || !(dt.asElement() instanceof TypeElement te)) {
      return true;
    }
    if (ROW_MAPPER_FQN.equals(te.getQualifiedName().toString())
        && !dt.getTypeArguments().isEmpty()) {
      return validateNoMediaTypes(
          dt.getTypeArguments().getFirst(), anchor, "RowMapper declaration", env);
    }
    return true;
  }
}
