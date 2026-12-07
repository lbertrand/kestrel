package io.kestrel.aot.features.mapping;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.ExecutableType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;

import io.kestrel.aot.features.mapping.MapperModels.Collaborator;
import io.kestrel.aot.features.mapping.MapperModels.CollaboratorCallElement;
import io.kestrel.aot.features.mapping.MapperModels.ComponentBinding;
import io.kestrel.aot.features.mapping.MapperModels.ContainerKind;
import io.kestrel.aot.features.mapping.MapperModels.ContainerMethodPlan;
import io.kestrel.aot.features.mapping.MapperModels.DelegateMethod;
import io.kestrel.aot.features.mapping.MapperModels.DirectRecordElement;
import io.kestrel.aot.features.mapping.MapperModels.ElementPlan;
import io.kestrel.aot.features.mapping.MapperModels.IdentityElement;
import io.kestrel.aot.features.mapping.MapperModels.MapperSpec;
import io.kestrel.aot.features.mapping.MapperModels.MethodPlan;
import io.kestrel.aot.features.mapping.MapperModels.ParamSpec;
import io.kestrel.aot.features.mapping.MapperModels.RecordMethodPlan;
import io.kestrel.aot.features.mapping.MapperModels.SelfCallElement;
import io.kestrel.aot.mapping.Mapper;
import io.kestrel.aot.mapping.Mapping;

import org.jspecify.annotations.Nullable;

/** Analyzes {@link Mapper} interfaces and builds validated {@link MapperSpec} plans. */
final class MapperSpecAnalyzer {

  private static final String MAPPER_FQN = Mapper.class.getName();

  private final ProcessingEnvironment env;
  private final Elements elements;
  private final Types types;

  MapperSpecAnalyzer(ProcessingEnvironment env) {
    this.env = env;
    this.elements = env.getElementUtils();
    this.types = env.getTypeUtils();
  }

  @Nullable MapperSpec analyze(TypeElement iface) {
    List<Collaborator> collaborators = extractCollaborators(iface);
    if (collaborators == null) {
      return null;
    }
    List<DelegateMethod> delegates = collectDelegates(iface, collaborators);
    MappingTypeAdapter typeAdapter = new MappingTypeAdapter(env, delegates);
    MappingSourceResolver resolver =
        new MappingSourceResolver(env, new MappingConstantParser(env), typeAdapter);

    List<MethodPlan> plans = new ArrayList<>();
    boolean failed = false;
    DeclaredType ifaceType = (DeclaredType) iface.asType();
    for (Element member : elements.getAllMembers(iface)) {
      if (!isAbstractInterfaceMethod(member)) {
        continue;
      }
      ExecutableElement exec = (ExecutableElement) member;
      MethodPlan plan = analyzeMethod(ifaceType, exec, typeAdapter, resolver);
      if (plan == null) {
        failed = true;
      } else {
        plans.add(plan);
      }
    }
    return failed ? null : new MapperSpec(iface, collaborators, plans);
  }

  private @Nullable List<Collaborator> extractCollaborators(TypeElement iface) {
    AnnotationMirror mirror = findMapperMirror(iface);
    List<Collaborator> result = new ArrayList<>();
    if (mirror == null) {
      return result;
    }
    for (var entry : mirror.getElementValues().entrySet()) {
      if (!"uses".equals(entry.getKey().getSimpleName().toString())) {
        continue;
      }
      if (!(entry.getValue().getValue() instanceof List<?> values)) {
        continue;
      }
      int idx = 0;
      for (Object item : values) {
        if (item instanceof AnnotationValue av && av.getValue() instanceof TypeMirror tm) {
          if (tm instanceof DeclaredType dt && dt.asElement() instanceof TypeElement te) {
            result.add(new Collaborator(te, "collaborator" + idx++));
          } else {
            error(iface, "@Mapper(uses) entries must be class or interface types");
            return null;
          }
        }
      }
    }
    return result;
  }

  private List<DelegateMethod> collectDelegates(
      TypeElement iface, List<Collaborator> collaborators) {
    List<DelegateMethod> delegates = new ArrayList<>();
    DeclaredType ifaceType = (DeclaredType) iface.asType();
    for (Element member : elements.getAllMembers(iface)) {
      if (isOneArgCallable(member, false)) {
        ExecutableElement exec = (ExecutableElement) member;
        ExecutableType resolved = (ExecutableType) types.asMemberOf(ifaceType, exec);
        delegates.add(
            new DelegateMethod(
                null,
                exec.getSimpleName().toString(),
                resolved.getParameterTypes().getFirst(),
                resolved.getReturnType()));
      }
    }
    for (Collaborator collab : collaborators) {
      DeclaredType collabType = (DeclaredType) collab.type().asType();
      for (Element member : elements.getAllMembers(collab.type())) {
        if (isOneArgCallable(member, true)) {
          ExecutableElement exec = (ExecutableElement) member;
          ExecutableType resolved = (ExecutableType) types.asMemberOf(collabType, exec);
          delegates.add(
              new DelegateMethod(
                  collab.fieldName(),
                  exec.getSimpleName().toString(),
                  resolved.getParameterTypes().getFirst(),
                  resolved.getReturnType()));
        }
      }
    }
    return delegates;
  }

  private @Nullable MethodPlan analyzeMethod(
      DeclaredType ifaceType,
      ExecutableElement exec,
      MappingTypeAdapter typeAdapter,
      MappingSourceResolver resolver) {
    ExecutableType resolved = (ExecutableType) types.asMemberOf(ifaceType, exec);
    List<? extends VariableElement> rawParams = exec.getParameters();
    List<? extends TypeMirror> resolvedParamTypes = resolved.getParameterTypes();
    TypeMirror returnType = resolved.getReturnType();

    if (rawParams.isEmpty()) {
      error(exec, "@Mapper method must declare at least one parameter: " + exec.getSimpleName());
      return null;
    }
    if (returnType.getKind() == TypeKind.VOID) {
      error(exec, "@Mapper method must not return void: " + exec.getSimpleName());
      return null;
    }

    List<ParamSpec> params = new ArrayList<>(rawParams.size());
    for (int i = 0; i < rawParams.size(); i++) {
      params.add(
          new ParamSpec(rawParams.get(i).getSimpleName().toString(), resolvedParamTypes.get(i)));
    }

    Mapping[] mappings = exec.getAnnotationsByType(Mapping.class);
    ContainerKind srcKind =
        params.size() == 1 ? MappingTypeAdapter.containerKind(params.getFirst().type()) : null;
    ContainerKind tgtKind = MappingTypeAdapter.containerKind(returnType);
    if (srcKind != null && srcKind == tgtKind) {
      return analyzeContainerMethod(
          exec, params.getFirst(), returnType, srcKind, mappings, typeAdapter, resolver);
    }
    if (!(returnType instanceof DeclaredType dt)
        || dt.asElement().getKind() != ElementKind.RECORD) {
      error(
          exec,
          "@Mapper method must return a Java record or lifted List/Set/Optional: "
              + exec.getSimpleName());
      return null;
    }
    Set<String> requiredNonNullParams = new LinkedHashSet<>();
    List<ComponentBinding> bindings =
        resolver.bindRecordComponents(
            exec,
            params,
            (TypeElement) dt.asElement(),
            mappings,
            requiredNonNullParams,
            new HashSet<>());
    if (bindings == null) {
      return null;
    }
    return new RecordMethodPlan(
        exec,
        params,
        returnType,
        (TypeElement) dt.asElement(),
        bindings,
        List.copyOf(requiredNonNullParams));
  }

  private @Nullable ContainerMethodPlan analyzeContainerMethod(
      ExecutableElement exec,
      ParamSpec param,
      TypeMirror returnType,
      ContainerKind kind,
      Mapping[] mappings,
      MappingTypeAdapter typeAdapter,
      MappingSourceResolver resolver) {
    if (mappings.length > 0) {
      error(
          exec,
          "@Mapping annotations are not supported on container lifting methods: "
              + exec.getSimpleName());
      return null;
    }
    TypeMirror srcElem = MappingTypeAdapter.singleTypeArg(param.type());
    TypeMirror tgtElem = MappingTypeAdapter.singleTypeArg(returnType);
    if (srcElem == null || tgtElem == null) {
      return null;
    }
    ElementPlan elementPlan = resolveElementPlan(exec, srcElem, tgtElem, typeAdapter, resolver);
    if (elementPlan == null) {
      return null;
    }
    return new ContainerMethodPlan(
        exec, param.name(), param.type(), returnType, kind, srcElem, tgtElem, elementPlan);
  }

  private @Nullable ElementPlan resolveElementPlan(
      ExecutableElement exec,
      TypeMirror srcElem,
      TypeMirror tgtElem,
      MappingTypeAdapter typeAdapter,
      MappingSourceResolver resolver) {
    DelegateMethod delegate = typeAdapter.findDelegate(srcElem, tgtElem);
    if (delegate != null) {
      return delegate.ownerField() == null
          ? new SelfCallElement(delegate.methodName())
          : new CollaboratorCallElement(delegate.ownerField(), delegate.methodName());
    }
    if (types.isAssignable(srcElem, tgtElem)) {
      return new IdentityElement();
    }
    if (MappingTypeAdapter.isRecord(srcElem) && MappingTypeAdapter.isRecord(tgtElem)) {
      TypeElement targetRecord = (TypeElement) ((DeclaredType) tgtElem).asElement();
      List<ComponentBinding> bindings =
          resolver.bindRecordComponents(
              exec,
              List.of(new ParamSpec("kestrelItem", srcElem)),
              targetRecord,
              new Mapping[0],
              new LinkedHashSet<>(),
              new HashSet<>());
      return bindings == null ? null : new DirectRecordElement(targetRecord, bindings);
    }
    error(exec, "No element mapping found from " + srcElem + " to " + tgtElem);
    return null;
  }

  private static boolean isAbstractInterfaceMethod(Element member) {
    if (member.getKind() != ElementKind.METHOD) {
      return false;
    }
    ExecutableElement exec = (ExecutableElement) member;
    if (!exec.getModifiers().contains(Modifier.ABSTRACT)) {
      return false;
    }
    var enclosing = exec.getEnclosingElement();
    return enclosing != null && !"java.lang.Object".equals(enclosing.toString());
  }

  private static boolean isOneArgCallable(Element member, boolean requirePublic) {
    if (member.getKind() != ElementKind.METHOD) {
      return false;
    }
    ExecutableElement exec = (ExecutableElement) member;
    if (exec.getModifiers().contains(Modifier.STATIC) || exec.getParameters().size() != 1) {
      return false;
    }
    if (requirePublic && !exec.getModifiers().contains(Modifier.PUBLIC)) {
      return false;
    }
    var enclosing = exec.getEnclosingElement();
    return enclosing != null && !"java.lang.Object".equals(enclosing.toString());
  }

  private static @Nullable AnnotationMirror findMapperMirror(TypeElement iface) {
    for (AnnotationMirror mirror : iface.getAnnotationMirrors()) {
      if (MAPPER_FQN.equals(mirror.getAnnotationType().toString())) {
        return mirror;
      }
    }
    return null;
  }

  private void error(Element anchor, String message) {
    env.getMessager().printMessage(Diagnostic.Kind.ERROR, message, anchor);
  }
}
