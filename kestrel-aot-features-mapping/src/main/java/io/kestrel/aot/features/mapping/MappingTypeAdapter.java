package io.kestrel.aot.features.mapping;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

import io.kestrel.aot.features.mapping.MapperModels.ContainerKind;
import io.kestrel.aot.features.mapping.MapperModels.DelegateMethod;

import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * Adapts resolved source expressions to target component types (Optional, delegates, containers).
 */
final class MappingTypeAdapter {

  private final ProcessingEnvironment env;
  private final Types types;
  private final List<DelegateMethod> delegates;

  MappingTypeAdapter(ProcessingEnvironment env, List<DelegateMethod> delegates) {
    this.env = env;
    this.types = env.getTypeUtils();
    this.delegates = delegates;
  }

  @Nullable CodeBlock adapt(
      CodeBlock sourceExpr,
      TypeMirror sourceType,
      TypeMirror targetType,
      Element anchor,
      String targetName,
      InlineRecordMapper inlineMapper,
      Set<String> visitingRecords) {
    if (types.isAssignable(sourceType, targetType)) {
      return sourceExpr;
    }
    TypeMirror srcOpt = unwrapOptionalType(sourceType);
    TypeMirror tgtOpt = unwrapOptionalType(targetType);
    if (srcOpt != null || tgtOpt != null) {
      return adaptOptional(sourceExpr, sourceType, targetType, srcOpt, tgtOpt, anchor, targetName);
    }
    DelegateMethod delegate = findDelegate(sourceType, targetType);
    if (delegate != null) {
      return invokeDelegate(delegate, sourceExpr);
    }
    CodeBlock lifted =
        adaptContainer(sourceExpr, sourceType, targetType, inlineMapper, visitingRecords);
    if (lifted != null) {
      return lifted;
    }
    if (isRecord(sourceType) && isRecord(targetType)) {
      return inlineMapper.mapInline(sourceExpr, sourceType, targetType, visitingRecords);
    }
    error(
        anchor,
        "Incompatible types for target component '"
            + targetName
            + "': cannot map "
            + sourceType
            + " to "
            + targetType);
    return null;
  }

  private @Nullable CodeBlock adaptOptional(
      CodeBlock sourceExpr,
      TypeMirror sourceType,
      TypeMirror targetType,
      @Nullable TypeMirror srcOpt,
      @Nullable TypeMirror tgtOpt,
      Element anchor,
      String targetName) {
    if (srcOpt != null && tgtOpt != null) {
      return adaptOptionalToOptional(
          sourceExpr, sourceType, targetType, srcOpt, tgtOpt, anchor, targetName);
    }
    if (srcOpt != null) {
      return unwrapToTarget(sourceExpr, srcOpt, targetType, anchor, targetName);
    }
    return wrapToOptional(
        sourceExpr, sourceType, targetType, Objects.requireNonNull(tgtOpt), anchor, targetName);
  }

  private @Nullable CodeBlock adaptOptionalToOptional(
      CodeBlock sourceExpr,
      TypeMirror sourceType,
      TypeMirror targetType,
      TypeMirror srcInner,
      TypeMirror tgtInner,
      Element anchor,
      String targetName) {
    if (types.isAssignable(srcInner, tgtInner)) {
      return sourceExpr;
    }
    DelegateMethod delegate = findDelegate(srcInner, tgtInner);
    if (delegate != null) {
      return CodeBlock.of("($L).map($L)", sourceExpr, methodRef(delegate));
    }
    error(
        anchor,
        "Incompatible Optional types for '"
            + targetName
            + "': "
            + sourceType
            + " to "
            + targetType);
    return null;
  }

  private @Nullable CodeBlock unwrapToTarget(
      CodeBlock sourceExpr,
      TypeMirror srcInner,
      TypeMirror targetType,
      Element anchor,
      String targetName) {
    if (targetType.getKind().isPrimitive()) {
      error(
          anchor,
          "Cannot unwrap Optional to primitive component '"
              + targetName
              + "' without defaultExpression");
      return null;
    }
    if (types.isAssignable(srcInner, targetType)) {
      return CodeBlock.of("($L).orElse(null)", sourceExpr);
    }
    DelegateMethod delegate = findDelegate(srcInner, targetType);
    if (delegate != null) {
      return CodeBlock.of("($L).map($L).orElse(null)", sourceExpr, methodRef(delegate));
    }
    error(
        anchor,
        "Cannot unwrap Optional<" + srcInner + "> to " + targetType + " for '" + targetName + "'");
    return null;
  }

  private @Nullable CodeBlock wrapToOptional(
      CodeBlock sourceExpr,
      TypeMirror sourceType,
      TypeMirror targetType,
      TypeMirror tgtInner,
      Element anchor,
      String targetName) {
    if (sourceType.getKind().isPrimitive()) {
      TypeMirror boxed =
          types.boxedClass((javax.lang.model.type.PrimitiveType) sourceType).asType();
      if (types.isAssignable(boxed, tgtInner)) {
        return CodeBlock.of("$T.of($L)", Optional.class, sourceExpr);
      }
    }
    if (types.isAssignable(sourceType, tgtInner)) {
      return CodeBlock.of("$T.ofNullable($L)", Optional.class, sourceExpr);
    }
    DelegateMethod delegate = findDelegate(sourceType, tgtInner);
    if (delegate != null) {
      return CodeBlock.of(
          "$T.ofNullable($L).map($L)", Optional.class, sourceExpr, methodRef(delegate));
    }
    error(
        anchor, "Cannot wrap " + sourceType + " into " + targetType + " for '" + targetName + "'");
    return null;
  }

  private @Nullable CodeBlock adaptContainer(
      CodeBlock sourceExpr,
      TypeMirror sourceType,
      TypeMirror targetType,
      InlineRecordMapper inlineMapper,
      Set<String> visitingRecords) {
    ContainerKind srcKind = containerKind(sourceType);
    ContainerKind tgtKind = containerKind(targetType);
    if (srcKind == null || srcKind != tgtKind || srcKind == ContainerKind.OPTIONAL) {
      return null;
    }
    TypeMirror srcElem = singleTypeArg(sourceType);
    TypeMirror tgtElem = singleTypeArg(targetType);
    if (srcElem == null || tgtElem == null) {
      return null;
    }
    CodeBlock mapperFn = resolveContainerMapperFn(srcElem, tgtElem, inlineMapper, visitingRecords);
    if (mapperFn == null) {
      return null;
    }
    if (srcKind == ContainerKind.LIST) {
      return CodeBlock.of(
          "($L == null ? $T.of() : $L.stream().map($L).toList())",
          sourceExpr,
          List.class,
          sourceExpr,
          mapperFn);
    }
    return CodeBlock.of(
        "($L == null ? $T.of() : $L.stream().map($L).collect($T.toUnmodifiableSet()))",
        sourceExpr,
        Set.class,
        sourceExpr,
        mapperFn,
        Collectors.class);
  }

  private @Nullable CodeBlock resolveContainerMapperFn(
      TypeMirror srcElem,
      TypeMirror tgtElem,
      InlineRecordMapper inlineMapper,
      Set<String> visitingRecords) {
    DelegateMethod delegate = findDelegate(srcElem, tgtElem);
    if (delegate != null) {
      return methodRef(delegate);
    }
    if (isRecord(srcElem) && isRecord(tgtElem)) {
      CodeBlock inlineBody =
          inlineMapper.mapInline(CodeBlock.of("elem"), srcElem, tgtElem, visitingRecords);
      return inlineBody == null ? null : CodeBlock.of("elem -> $L", inlineBody);
    }
    return null;
  }

  @Nullable DelegateMethod findDelegate(TypeMirror sourceType, TypeMirror targetType) {
    for (DelegateMethod candidate : delegates) {
      if (types.isAssignable(sourceType, candidate.paramType())
          && types.isAssignable(candidate.returnType(), targetType)) {
        return candidate;
      }
    }
    return null;
  }

  private static CodeBlock invokeDelegate(DelegateMethod delegate, CodeBlock arg) {
    if (delegate.ownerField() == null) {
      return CodeBlock.of("$L($L)", delegate.methodName(), arg);
    }
    return CodeBlock.of("$L.$L($L)", delegate.ownerField(), delegate.methodName(), arg);
  }

  private static CodeBlock methodRef(DelegateMethod delegate) {
    if (delegate.ownerField() == null) {
      return CodeBlock.of("this::$L", delegate.methodName());
    }
    return CodeBlock.of("$L::$L", delegate.ownerField(), delegate.methodName());
  }

  static @Nullable ContainerKind containerKind(TypeMirror type) {
    if (!(type instanceof DeclaredType dt) || dt.getTypeArguments().size() != 1) {
      return null;
    }
    String fqcn = ((TypeElement) dt.asElement()).getQualifiedName().toString();
    return switch (fqcn) {
      case "java.util.List" -> ContainerKind.LIST;
      case "java.util.Set" -> ContainerKind.SET;
      case "java.util.Optional" -> ContainerKind.OPTIONAL;
      default -> null;
    };
  }

  static @Nullable TypeMirror singleTypeArg(TypeMirror type) {
    if (type instanceof DeclaredType dt && dt.getTypeArguments().size() == 1) {
      return dt.getTypeArguments().getFirst();
    }
    return null;
  }

  static @Nullable TypeMirror unwrapOptionalType(TypeMirror type) {
    return containerKind(type) == ContainerKind.OPTIONAL ? singleTypeArg(type) : null;
  }

  static boolean isRecord(TypeMirror type) {
    return type instanceof DeclaredType dt && dt.asElement().getKind() == ElementKind.RECORD;
  }

  private void error(Element anchor, String message) {
    env.getMessager().printMessage(Diagnostic.Kind.ERROR, message, anchor);
  }

  @FunctionalInterface
  interface InlineRecordMapper {
    @Nullable CodeBlock mapInline(
        CodeBlock sourceExpr, TypeMirror sourceType, TypeMirror targetType, Set<String> visiting);
  }
}
