package io.kestrel.aot.features.cache;

import java.io.IOException;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Bean;
import io.kestrel.aot.annotations.Factory;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Named;
import io.kestrel.aot.cache.CacheSpec;
import io.kestrel.aot.cache.CacheSpecs;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link KestrelAotExtension} validating {@link CacheSpec} declarations and generating
 * {@code @Factory} classes providing {@code @Bean @Named} {@code io.kestrel.cache.Cache<K, V>}
 * instances with automatic {@code LifecycleComponent} shutdown registration.
 */
@AutoService(KestrelAotExtension.class)
public class CacheAotExtension implements KestrelAotExtension {

  private static final String GENERATED_DEFAULT_PACKAGE = "io.kestrel.generated";
  private static final ClassName CACHE_CLASS = ClassName.get("io.kestrel.cache", "Cache");
  private static final ClassName DURATION_CLASS = ClassName.get(Duration.class);

  private @Nullable ProcessingEnvironment processingEnv;
  private final Set<String> analyzedTypes = new HashSet<>();
  private final Set<String> seenNames = new HashSet<>();
  private final List<CacheUnit> pendingUnits = new ArrayList<>();
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(CacheSpec.class.getName(), CacheSpecs.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    Set<TypeElement> owners = new LinkedHashSet<>();
    collectOwners(roundEnv, CacheSpec.class, owners);
    collectOwners(roundEnv, CacheSpecs.class, owners);
    for (TypeElement owner : owners) {
      if (analyzedTypes.add(owner.getQualifiedName().toString())) {
        analyzeOwner(owner);
      }
    }
  }

  @Override
  public void generateInitial() throws IOException {
    if (hasErrors) {
      return;
    }
    for (CacheUnit unit : pendingUnits) {
      if (!unit.generated) {
        unit.generated = true;
        writeFactoryClass(unit);
      }
    }
  }

  @Override
  public void generate() {}

  private static void collectOwners(
      RoundEnvironment roundEnv,
      Class<? extends java.lang.annotation.Annotation> annotation,
      Set<TypeElement> owners) {
    for (Element el : roundEnv.getElementsAnnotatedWith(annotation)) {
      if (el instanceof TypeElement typeElement) {
        owners.add(typeElement);
      }
    }
  }

  private void analyzeOwner(TypeElement owner) {
    if (owner.getKind() != ElementKind.CLASS
        || (owner.getAnnotation(Kestrel.class) == null
            && owner.getAnnotation(Factory.class) == null)) {
      error(owner, "@CacheSpec must be declared on a @Kestrel or @Factory class");
      return;
    }
    List<AnnotationMirror> mirrors = extractCacheSpecMirrors(owner);
    List<ValidatedSpec> specs = new ArrayList<>();
    for (AnnotationMirror mirror : mirrors) {
      ValidatedSpec validated = validateMirror(owner, mirror);
      if (validated != null) {
        specs.add(validated);
      }
    }
    if (!hasErrors && !specs.isEmpty()) {
      specs.sort(Comparator.comparing(ValidatedSpec::name));
      pendingUnits.add(new CacheUnit(owner, specs));
    }
  }

  private List<AnnotationMirror> extractCacheSpecMirrors(TypeElement owner) {
    List<AnnotationMirror> result = new ArrayList<>();
    for (AnnotationMirror mirror : owner.getAnnotationMirrors()) {
      String fqn = mirror.getAnnotationType().toString();
      if (CacheSpec.class.getName().equals(fqn)) {
        result.add(mirror);
      } else if (CacheSpecs.class.getName().equals(fqn)) {
        extractContainerMirrors(mirror, result);
      }
    }
    return result;
  }

  private static void extractContainerMirrors(
      AnnotationMirror containerMirror, List<AnnotationMirror> out) {
    for (var entry : containerMirror.getElementValues().entrySet()) {
      if ("value".equals(entry.getKey().getSimpleName().toString())
          && entry.getValue().getValue() instanceof List<?> items) {
        for (Object item : items) {
          if (item instanceof AnnotationValue val
              && val.getValue() instanceof AnnotationMirror nested) {
            out.add(nested);
          }
        }
      }
    }
  }

  private @Nullable ValidatedSpec validateMirror(TypeElement owner, AnnotationMirror mirror) {
    Map<String, AnnotationValue> values = readValuesWithDefaults(mirror);
    String name = String.valueOf(requireValue(values, "name").getValue()).trim();
    if (name.isEmpty()) {
      error(owner, "@CacheSpec name must not be blank");
      return null;
    }
    if (!seenNames.add(name)) {
      error(owner, "Duplicate @CacheSpec name: '" + name + "'");
      return null;
    }
    int maxSize = ((Integer) requireValue(values, "maxSize").getValue()).intValue();
    if (maxSize < 1) {
      error(owner, "@CacheSpec '" + name + "' maxSize must be >= 1, got " + maxSize);
      return null;
    }
    String ttlRaw = String.valueOf(requireValue(values, "ttl").getValue()).trim();
    if (!isValidPositiveDuration(ttlRaw)) {
      error(
          owner,
          "@CacheSpec '"
              + name
              + "' ttl must be a positive ISO-8601 duration, got '"
              + ttlRaw
              + "'");
      return null;
    }
    TypeMirror keyType = (TypeMirror) requireValue(values, "keyType").getValue();
    TypeMirror valueType = (TypeMirror) requireValue(values, "valueType").getValue();
    if (keyType.getKind() != TypeKind.DECLARED || valueType.getKind() != TypeKind.DECLARED) {
      error(owner, "@CacheSpec '" + name + "' keyType and valueType must be reference types");
      return null;
    }
    return new ValidatedSpec(name, maxSize, ttlRaw, keyType, valueType);
  }

  private static AnnotationValue requireValue(Map<String, AnnotationValue> values, String key) {
    return Objects.requireNonNull(values.get(key), () -> "Missing annotation attribute: " + key);
  }

  private Map<String, AnnotationValue> readValuesWithDefaults(AnnotationMirror mirror) {
    Map<String, AnnotationValue> result = new HashMap<>();
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry :
        requireEnv().getElementUtils().getElementValuesWithDefaults(mirror).entrySet()) {
      result.put(entry.getKey().getSimpleName().toString(), entry.getValue());
    }
    return result;
  }

  private static boolean isValidPositiveDuration(String raw) {
    if (raw.isEmpty()) {
      return false;
    }
    try {
      Duration parsed = Duration.parse(raw);
      return !parsed.isZero() && !parsed.isNegative();
    } catch (DateTimeParseException ignored) {
      return false;
    }
  }

  private void writeFactoryClass(CacheUnit unit) throws IOException {
    String pkg =
        requireEnv().getElementUtils().getPackageOf(unit.owner).getQualifiedName().toString();
    String targetPkg = pkg.isEmpty() ? GENERATED_DEFAULT_PACKAGE : pkg;
    String className = unit.owner.getSimpleName() + "_CacheFactory";

    TypeSpec.Builder typeBuilder =
        TypeSpec.classBuilder(className)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addAnnotation(Factory.class);

    int index = 0;
    for (ValidatedSpec spec : unit.specs) {
      typeBuilder.addMethod(buildBeanMethod(spec, index++));
    }

    JavaFile.builder(targetPkg, typeBuilder.build()).build().writeTo(requireEnv().getFiler());
  }

  private static MethodSpec buildBeanMethod(ValidatedSpec spec, int index) {
    TypeName keyTypeName = TypeName.get(spec.keyType());
    TypeName valueTypeName = TypeName.get(spec.valueType());
    ParameterizedTypeName cacheType =
        ParameterizedTypeName.get(CACHE_CLASS, keyTypeName, valueTypeName);
    return MethodSpec.methodBuilder("cache" + index)
        .addModifiers(Modifier.PUBLIC)
        .addAnnotation(Bean.class)
        .addAnnotation(
            AnnotationSpec.builder(Named.class).addMember("value", "$S", spec.name()).build())
        .returns(cacheType)
        .addStatement(
            "return $T.<$T, $T>builder($S).maxSize($L).ttl($T.parse($S)).build()",
            CACHE_CLASS,
            keyTypeName,
            valueTypeName,
            spec.name(),
            spec.maxSize(),
            DURATION_CLASS,
            spec.ttl())
        .build();
  }

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "processingEnv not initialized");
  }

  private void error(Element element, String message) {
    hasErrors = true;
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  private record ValidatedSpec(
      String name, int maxSize, String ttl, TypeMirror keyType, TypeMirror valueType) {}

  private static final class CacheUnit {
    final TypeElement owner;
    final List<ValidatedSpec> specs;
    boolean generated;

    CacheUnit(TypeElement owner, List<ValidatedSpec> specs) {
      this.owner = owner;
      this.specs = List.copyOf(specs);
    }
  }
}
