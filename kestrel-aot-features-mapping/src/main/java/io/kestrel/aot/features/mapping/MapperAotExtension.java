package io.kestrel.aot.features.mapping;

import java.io.IOException;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.features.mapping.MapperModels.MapperSpec;
import io.kestrel.aot.mapping.Mapper;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.JavaFile;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link KestrelAotExtension} generating {@code *_Impl} {@code @Singleton} classes for
 * {@link Mapper}-annotated interfaces.
 */
@AutoService(KestrelAotExtension.class)
public class MapperAotExtension implements KestrelAotExtension {

  private @Nullable ProcessingEnvironment processingEnv;
  private final Map<String, MapperSpec> pendingMappers = new LinkedHashMap<>();
  private final Set<String> generatedMappers = new HashSet<>();

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(Mapper.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    MapperSpecAnalyzer analyzer = new MapperSpecAnalyzer(requireEnv());
    for (Element element : roundEnv.getElementsAnnotatedWith(Mapper.class)) {
      if (!(element instanceof TypeElement typeElement)) {
        continue;
      }
      String fqcn = typeElement.getQualifiedName().toString();
      if (generatedMappers.contains(fqcn) || pendingMappers.containsKey(fqcn)) {
        continue;
      }
      if (typeElement.getKind() != ElementKind.INTERFACE) {
        requireEnv()
            .getMessager()
            .printMessage(
                Diagnostic.Kind.ERROR,
                "@Mapper can only be applied to interfaces: " + fqcn,
                typeElement);
        continue;
      }
      MapperSpec spec = analyzer.analyze(typeElement);
      if (spec != null) {
        pendingMappers.put(fqcn, spec);
      }
    }
  }

  @Override
  public void generateInitial() throws IOException {
    if (pendingMappers.isEmpty()) {
      return;
    }
    MapperClassGenerator generator = new MapperClassGenerator(requireEnv());
    for (Map.Entry<String, MapperSpec> entry : pendingMappers.entrySet()) {
      String fqcn = entry.getKey();
      if (generatedMappers.add(fqcn)) {
        JavaFile file = generator.generate(entry.getValue());
        file.writeTo(requireEnv().getFiler());
      }
    }
    pendingMappers.clear();
  }

  @Override
  public void generate() {}
}
