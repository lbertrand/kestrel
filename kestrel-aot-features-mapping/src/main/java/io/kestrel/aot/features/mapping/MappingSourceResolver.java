package io.kestrel.aot.features.mapping;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.features.mapping.MapperModels.ComponentBinding;
import io.kestrel.aot.features.mapping.MapperModels.ParamSpec;
import io.kestrel.aot.mapping.Mapping;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/** Resolves target record component bindings from parameters, paths, constants, and defaults. */
final class MappingSourceResolver {

  private final ProcessingEnvironment env;
  private final MappingConstantParser constantParser;
  private final MappingTypeAdapter typeAdapter;

  MappingSourceResolver(
      ProcessingEnvironment env,
      MappingConstantParser constantParser,
      MappingTypeAdapter typeAdapter) {
    this.env = env;
    this.constantParser = constantParser;
    this.typeAdapter = typeAdapter;
  }

  @Nullable List<ComponentBinding> bindRecordComponents(
      Element anchor,
      List<ParamSpec> params,
      TypeElement targetRecord,
      Mapping[] annotations,
      Set<String> requiredNonNullParams,
      Set<String> visitingRecords) {
    List<? extends RecordComponentElement> components = targetRecord.getRecordComponents();
    Map<String, Mapping> byTarget = indexMappings(anchor, components, annotations);
    if (byTarget == null) {
      return null;
    }
    List<ComponentBinding> bindings = new ArrayList<>(components.size());
    boolean failed = false;
    for (RecordComponentElement comp : components) {
      String targetName = comp.getSimpleName().toString();
      CodeBlock expr =
          resolveComponent(
              anchor,
              params,
              targetName,
              comp.asType(),
              byTarget.get(targetName),
              requiredNonNullParams,
              visitingRecords);
      if (expr == null) {
        failed = true;
      } else {
        bindings.add(new ComponentBinding(targetName, expr));
      }
    }
    return failed ? null : bindings;
  }

  private @Nullable Map<String, Mapping> indexMappings(
      Element anchor, List<? extends RecordComponentElement> components, Mapping[] annotations) {
    Set<String> validTargets = new LinkedHashSet<>();
    for (RecordComponentElement comp : components) {
      validTargets.add(comp.getSimpleName().toString());
    }
    Map<String, Mapping> map = new HashMap<>();
    for (Mapping m : annotations) {
      String target = m.target().trim();
      if (target.isEmpty()) {
        error(anchor, "@Mapping target must not be blank");
        return null;
      }
      if (!validTargets.contains(target)) {
        error(
            anchor,
            "@Mapping target '" + target + "' does not exist on record " + anchor.getSimpleName());
        return null;
      }
      if (map.putIfAbsent(target, m) != null) {
        error(anchor, "Duplicate @Mapping for target '" + target + "'");
        return null;
      }
    }
    return map;
  }

  private @Nullable CodeBlock resolveComponent(
      Element anchor,
      List<ParamSpec> params,
      String targetName,
      TypeMirror targetType,
      @Nullable Mapping mapping,
      Set<String> requiredNonNullParams,
      Set<String> visitingRecords) {
    if (mapping == null) {
      return resolveImplicit(
          anchor, params, targetName, targetType, requiredNonNullParams, visitingRecords);
    }
    return resolveExplicit(
        anchor, params, targetName, targetType, mapping, requiredNonNullParams, visitingRecords);
  }

  private @Nullable CodeBlock resolveExplicit(
      Element anchor,
      List<ParamSpec> params,
      String targetName,
      TypeMirror targetType,
      Mapping mapping,
      Set<String> requiredNonNullParams,
      Set<String> visitingRecords) {
    if (!validateMappingAttributes(anchor, targetName, targetType, mapping)) {
      return null;
    }
    if (mapping.ignore()) {
      return MappingTypeAdapter.unwrapOptionalType(targetType) != null
          ? CodeBlock.of("$T.empty()", Optional.class)
          : CodeBlock.of("null");
    }
    if (!mapping.constant().isEmpty()) {
      return constantParser.parse(mapping.constant(), targetType, anchor, targetName);
    }
    if (mapping.source().isBlank()) {
      return CodeBlock.of("$L", mapping.defaultExpression());
    }
    return resolveSourceAndAdapt(
        anchor, params, targetName, targetType, mapping, requiredNonNullParams, visitingRecords);
  }

  private boolean validateMappingAttributes(
      Element anchor, String targetName, TypeMirror targetType, Mapping mapping) {
    if (mapping.ignore()) {
      return validateIgnoreAttribute(anchor, targetName, targetType, mapping);
    }
    boolean hasSource = !mapping.source().isBlank();
    boolean hasConst = !mapping.constant().isEmpty();
    boolean hasDefault = !mapping.defaultExpression().isBlank();
    if (hasConst && (hasSource || hasDefault)) {
      error(
          anchor,
          "@Mapping(constant) for '"
              + targetName
              + "' cannot combine with source or defaultExpression");
      return false;
    }
    if (!hasSource && !hasConst && !hasDefault) {
      error(
          anchor,
          "@Mapping for '"
              + targetName
              + "' must specify source, constant, defaultExpression, or ignore=true");
      return false;
    }
    return true;
  }

  private boolean validateIgnoreAttribute(
      Element anchor, String targetName, TypeMirror targetType, Mapping mapping) {
    if (!mapping.source().isBlank()
        || !mapping.constant().isEmpty()
        || !mapping.defaultExpression().isBlank()) {
      error(
          anchor,
          "@Mapping(ignore = true) for '"
              + targetName
              + "' cannot set source/constant/defaultExpression");
      return false;
    }
    if (targetType.getKind().isPrimitive()) {
      error(
          anchor, "@Mapping(ignore = true) cannot target primitive component '" + targetName + "'");
      return false;
    }
    return true;
  }

  private @Nullable CodeBlock resolveSourceAndAdapt(
      Element anchor,
      List<ParamSpec> params,
      String targetName,
      TypeMirror targetType,
      Mapping mapping,
      Set<String> requiredNonNullParams,
      Set<String> visitingRecords) {
    String sourcePath = mapping.source().trim();
    String defaultExpression = mapping.defaultExpression();
    ResolvedSource resolved = resolvePath(anchor, params, sourcePath, requiredNonNullParams);
    if (resolved == null) {
      return null;
    }
    boolean hasDefault = !defaultExpression.isBlank();
    if (hasDefault
        && MappingTypeAdapter.unwrapOptionalType(resolved.type()) != null
        && targetType.getKind().isPrimitive()) {
      return CodeBlock.of("($L).orElse($L)", resolved.expression(), defaultExpression);
    }
    CodeBlock adapted =
        typeAdapter.adapt(
            resolved.expression(),
            resolved.type(),
            targetType,
            anchor,
            targetName,
            (expr, srcT, tgtT, visiting) -> inlineNested(anchor, expr, srcT, tgtT, visiting),
            visitingRecords);
    if (adapted == null) {
      return null;
    }
    if (hasDefault && !targetType.getKind().isPrimitive()) {
      return CodeBlock.of(
          "($L != null ? $L : $L)", resolved.expression(), adapted, defaultExpression);
    }
    return adapted;
  }

  private @Nullable CodeBlock resolveImplicit(
      Element anchor,
      List<ParamSpec> params,
      String targetName,
      TypeMirror targetType,
      Set<String> requiredNonNullParams,
      Set<String> visitingRecords) {
    ResolvedSource resolved = findImplicitSource(anchor, params, targetName, requiredNonNullParams);
    if (resolved == null) {
      error(
          anchor,
          "Unmapped target component '"
              + targetName
              + "' on record (add @Mapping or ignore = true)");
      return null;
    }
    return typeAdapter.adapt(
        resolved.expression(),
        resolved.type(),
        targetType,
        anchor,
        targetName,
        (expr, srcT, tgtT, visiting) -> inlineNested(anchor, expr, srcT, tgtT, visiting),
        visitingRecords);
  }

  private @Nullable ResolvedSource findImplicitSource(
      Element anchor,
      List<ParamSpec> params,
      String targetName,
      Set<String> requiredNonNullParams) {
    if (params.size() == 1) {
      ParamSpec single = params.getFirst();
      ResolvedSource byComp =
          resolveRecordChain(single, List.of(targetName), requiredNonNullParams, false);
      if (byComp != null) {
        return byComp;
      }
      return targetName.equals(single.name())
          ? new ResolvedSource(CodeBlock.of("$L", single.name()), single.type())
          : null;
    }
    for (ParamSpec param : params) {
      if (targetName.equals(param.name())) {
        return new ResolvedSource(CodeBlock.of("$L", param.name()), param.type());
      }
    }
    return findUniqueRecordComponentAcrossParams(anchor, params, targetName, requiredNonNullParams);
  }

  private @Nullable ResolvedSource findUniqueRecordComponentAcrossParams(
      Element anchor,
      List<ParamSpec> params,
      String targetName,
      Set<String> requiredNonNullParams) {
    ResolvedSource match = null;
    for (ParamSpec param : params) {
      ResolvedSource candidate =
          resolveRecordChain(param, List.of(targetName), requiredNonNullParams, true);
      if (candidate != null) {
        if (match != null) {
          error(
              anchor,
              "Ambiguous component '"
                  + targetName
                  + "' found in multiple parameters; use @Mapping(source = \"...\")");
          return null;
        }
        match = candidate;
      }
    }
    return match;
  }

  private @Nullable ResolvedSource resolvePath(
      Element anchor,
      List<ParamSpec> params,
      String sourcePath,
      Set<String> requiredNonNullParams) {
    String[] segments = sourcePath.split("\\.");
    if (segments.length == 1) {
      return resolveSingleSegment(anchor, params, segments[0], sourcePath, requiredNonNullParams);
    }
    ParamSpec rootParam = findParamByName(params, segments[0]);
    List<String> chain = new ArrayList<>();
    boolean markRequired = params.size() > 1;
    if (rootParam != null) {
      for (int i = 1; i < segments.length; i++) {
        chain.add(segments[i]);
      }
    } else if (params.size() == 1) {
      rootParam = params.getFirst();
      chain.addAll(List.of(segments));
    }
    ResolvedSource resolved =
        rootParam == null
            ? null
            : resolveRecordChain(rootParam, chain, requiredNonNullParams, markRequired);
    if (resolved == null) {
      error(anchor, "Unresolved @Mapping source path: '" + sourcePath + "'");
    }
    return resolved;
  }

  private @Nullable ResolvedSource resolveSingleSegment(
      Element anchor,
      List<ParamSpec> params,
      String name,
      String sourcePath,
      Set<String> requiredNonNullParams) {
    ParamSpec direct = findParamByName(params, name);
    if (direct != null) {
      return new ResolvedSource(CodeBlock.of("$L", direct.name()), direct.type());
    }
    if (params.size() == 1) {
      ResolvedSource comp =
          resolveRecordChain(params.getFirst(), List.of(name), requiredNonNullParams, false);
      if (comp != null) {
        return comp;
      }
    }
    error(anchor, "Unresolved @Mapping source path: '" + sourcePath + "'");
    return null;
  }

  private static @Nullable ParamSpec findParamByName(List<ParamSpec> params, String name) {
    for (ParamSpec param : params) {
      if (name.equals(param.name())) {
        return param;
      }
    }
    return null;
  }

  private @Nullable ResolvedSource resolveRecordChain(
      ParamSpec root, List<String> chain, Set<String> requiredNonNullParams, boolean markRequired) {
    TypeMirror currentType = root.type();
    List<String> prefixes = new ArrayList<>();
    StringBuilder pathBuilder = new StringBuilder(root.name());
    for (String seg : chain) {
      RecordComponentElement comp = findRecordComponent(currentType, seg);
      if (comp == null) {
        return null;
      }
      prefixes.add(pathBuilder.toString());
      pathBuilder.append('.').append(seg).append("()");
      currentType = comp.asType();
    }
    if (markRequired && !root.type().getKind().isPrimitive()) {
      requiredNonNullParams.add(root.name());
    }
    if (prefixes.size() <= 1 || currentType.getKind().isPrimitive()) {
      return new ResolvedSource(CodeBlock.of("$L", pathBuilder.toString()), currentType);
    }
    StringBuilder guard = new StringBuilder("(");
    for (int i = 1; i < prefixes.size(); i++) {
      if (i > 1) {
        guard.append(" && ");
      }
      guard.append(prefixes.get(i)).append(" != null");
    }
    guard.append(" ? ").append(pathBuilder).append(" : null)");
    return new ResolvedSource(CodeBlock.of("$L", guard.toString()), currentType);
  }

  private static @Nullable RecordComponentElement findRecordComponent(
      TypeMirror type, String name) {
    if (!(type instanceof DeclaredType dt) || dt.asElement().getKind() != ElementKind.RECORD) {
      return null;
    }
    for (RecordComponentElement comp : ((TypeElement) dt.asElement()).getRecordComponents()) {
      if (name.equals(comp.getSimpleName().toString())) {
        return comp;
      }
    }
    return null;
  }

  @Nullable CodeBlock inlineNested(
      Element anchor,
      CodeBlock sourceExpr,
      TypeMirror sourceType,
      TypeMirror targetType,
      Set<String> visitingRecords) {
    String key = sourceType + "->" + targetType;
    if (!visitingRecords.add(key)) {
      error(anchor, "Cyclic nested record mapping detected: " + key);
      return null;
    }
    try {
      TypeElement targetRecord = (TypeElement) ((DeclaredType) targetType).asElement();
      Set<String> ignoredRequired = new LinkedHashSet<>();
      List<ComponentBinding> bindings =
          bindRecordComponents(
              anchor,
              List.of(new ParamSpec("nestedSrc", sourceType)),
              targetRecord,
              new Mapping[0],
              ignoredRequired,
              visitingRecords);
      if (bindings == null) {
        return null;
      }
      String rawExpr = sourceExpr.toString();
      CodeBlock.Builder call = CodeBlock.builder();
      call.add("($L == null ? null : new $T(", rawExpr, ClassName.get(targetRecord));
      for (int i = 0; i < bindings.size(); i++) {
        if (i > 0) {
          call.add(", ");
        }
        String arg = bindings.get(i).expression().toString().replace("nestedSrc.", rawExpr + ".");
        call.add("$L", arg);
      }
      call.add("))");
      return call.build();
    } finally {
      visitingRecords.remove(key);
    }
  }

  private void error(Element anchor, String message) {
    env.getMessager().printMessage(Diagnostic.Kind.ERROR, message, anchor);
  }

  private record ResolvedSource(CodeBlock expression, TypeMirror type) {}
}
