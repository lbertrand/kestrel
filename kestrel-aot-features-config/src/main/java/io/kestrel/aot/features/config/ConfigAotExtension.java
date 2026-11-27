package io.kestrel.aot.features.config;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.Config;
import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.config.ConfigSource;
import io.kestrel.aot.config.ConfigSources;
import io.kestrel.exception.ConfigException;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import org.jspecify.annotations.Nullable;

/**
 * AOT extension that validates {@link ConfigSource} declarations on {@code @Kestrel} classes and
 * contributes direct {@code DynamicConfig.builder()} wiring into the generated application
 * bootstrap, avoiding runtime {@link java.util.ServiceLoader} lookups.
 */
@AutoService(KestrelAotExtension.class)
public class ConfigAotExtension implements KestrelAotExtension {

  private static final ClassName DYNAMIC_CONFIG =
      ClassName.get("io.kestrel.config", "DynamicConfig");

  private @Nullable ProcessingEnvironment processingEnv;
  private final List<SourceEntry> entries = new ArrayList<>();
  private final Set<String> analyzedTypes = new HashSet<>();
  private @Nullable Duration pollInterval;
  private boolean watchFiles;
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(ConfigSource.class.getName(), ConfigSources.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    Set<TypeElement> candidates = new LinkedHashSet<>();
    collectCandidates(roundEnv.getElementsAnnotatedWith(ConfigSource.class), candidates);
    collectCandidates(roundEnv.getElementsAnnotatedWith(ConfigSources.class), candidates);
    for (TypeElement typeElement : candidates) {
      if (analyzedTypes.add(typeElement.getQualifiedName().toString())) {
        analyzeType(typeElement);
      }
    }
  }

  @Override
  public void generate() throws IOException {}

  @Override
  public @Nullable CodeBlock configExpression() {
    if (entries.isEmpty() || hasErrors) {
      return null;
    }
    CodeBlock.Builder call = CodeBlock.builder().add("$T.builder()", DYNAMIC_CONFIG);
    if (pollInterval != null) {
      call.add(".pollEvery(");
      call.add(emitDurationLiteral(pollInterval));
      call.add(")");
    } else if (watchFiles) {
      call.add(".watchFiles()");
    }
    for (SourceEntry entry : entries) {
      appendSourceCall(call, entry);
    }
    call.add(".build()");
    return call.build();
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar) {
    CodeBlock expr = configExpression();
    if (expr == null) {
      return List.of();
    }
    return List.of(CodeBlock.builder().add("$L.config(", builderVar).add(expr).add(");\n").build());
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    if (wiring != null && wiring.configVar() != null) {
      return List.of();
    }
    return contributeToApplication(builderVar);
  }

  private void collectCandidates(Set<? extends Element> elements, Set<TypeElement> candidates) {
    for (Element element : elements) {
      if (element instanceof TypeElement typeElement) {
        candidates.add(typeElement);
      }
    }
  }

  private void analyzeType(TypeElement typeElement) {
    if (typeElement.getAnnotation(Kestrel.class) == null) {
      reportError(
          "@ConfigSource must be declared on a class annotated with @Kestrel: "
              + typeElement.getQualifiedName(),
          typeElement);
      hasErrors = true;
      return;
    }
    for (ConfigSource ann : typeElement.getAnnotationsByType(ConfigSource.class)) {
      analyzeSourceAnnotation(typeElement, ann);
    }
  }

  private void analyzeSourceAnnotation(TypeElement typeElement, ConfigSource ann) {
    SourceSpec spec = resolveSourceSpec(typeElement, ann);
    if (spec == null) {
      return;
    }
    if (!validateRefreshOptions(typeElement, ann, spec.kind())) {
      return;
    }
    entries.add(new SourceEntry(spec.kind(), spec.location(), ann.optional()));
  }

  private @Nullable SourceSpec resolveSourceSpec(TypeElement typeElement, ConfigSource ann) {
    List<SourceSpec> specs = new ArrayList<>(4);
    addIfNonBlank(specs, SourceKind.FILE, ann.file());
    addIfNonBlank(specs, SourceKind.DIRECTORY, ann.directory());
    addIfNonBlank(specs, SourceKind.CLASSPATH, ann.classpath());
    addIfNonBlank(specs, SourceKind.URL, ann.url());

    if (specs.size() != 1) {
      reportError(
          "@ConfigSource must specify exactly one of file, directory, classpath, or url",
          typeElement);
      hasErrors = true;
      return null;
    }
    SourceSpec spec = specs.getFirst();
    if (spec.kind() == SourceKind.URL && !isValidUrl(spec.location())) {
      reportError("@ConfigSource url is invalid: " + spec.location(), typeElement);
      hasErrors = true;
      return null;
    }
    return spec;
  }

  private void addIfNonBlank(List<SourceSpec> specs, SourceKind kind, String rawValue) {
    if (!rawValue.isBlank()) {
      specs.add(new SourceSpec(kind, rawValue.trim()));
    }
  }

  private boolean validateRefreshOptions(
      TypeElement typeElement, ConfigSource ann, SourceKind kind) {
    String rawPoll = ann.pollInterval().trim();
    boolean hasPoll = !rawPoll.isEmpty();
    boolean hasWatch = ann.watch();

    if (kind == SourceKind.CLASSPATH && (hasPoll || hasWatch)) {
      reportError(
          "@ConfigSource watch/pollInterval is not supported on classpath sources", typeElement);
      hasErrors = true;
      return false;
    }
    if (kind == SourceKind.URL && hasWatch) {
      reportError(
          "@ConfigSource watch is not supported on url sources; use pollInterval instead",
          typeElement);
      hasErrors = true;
      return false;
    }
    if (hasPoll && hasWatch) {
      reportError("@ConfigSource cannot combine watch = true with pollInterval", typeElement);
      hasErrors = true;
      return false;
    }
    return applyRefreshSettings(typeElement, rawPoll, hasPoll, hasWatch);
  }

  private boolean applyRefreshSettings(
      TypeElement typeElement, String rawPoll, boolean hasPoll, boolean hasWatch) {
    if (hasWatch) {
      if (this.pollInterval != null) {
        reportError("@ConfigSource cannot combine watch = true with pollInterval", typeElement);
        hasErrors = true;
        return false;
      }
      this.watchFiles = true;
      return true;
    }
    if (!hasPoll) {
      return true;
    }
    if (this.watchFiles) {
      reportError("@ConfigSource cannot combine watch = true with pollInterval", typeElement);
      hasErrors = true;
      return false;
    }
    Duration parsed = parsePositiveDuration(rawPoll, typeElement);
    if (parsed == null) {
      return false;
    }
    if (this.pollInterval != null && !this.pollInterval.equals(parsed)) {
      reportError(
          "Conflicting @ConfigSource pollInterval values on " + typeElement.getQualifiedName(),
          typeElement);
      hasErrors = true;
      return false;
    }
    this.pollInterval = parsed;
    return true;
  }

  private @Nullable Duration parsePositiveDuration(String rawPoll, TypeElement typeElement) {
    try {
      Duration duration = Config.fromMap(Map.of("v", rawPoll)).getDuration("v").orElseThrow();
      if (duration.isZero() || duration.isNegative()) {
        reportError(
            "@ConfigSource pollInterval must be a positive duration: " + rawPoll, typeElement);
        hasErrors = true;
        return null;
      }
      return duration;
    } catch (ConfigException e) {
      reportError(
          "@ConfigSource pollInterval must be a positive duration: " + rawPoll, typeElement);
      hasErrors = true;
      return null;
    }
  }

  private boolean isValidUrl(String rawUrl) {
    try {
      URI.create(rawUrl).toURL();
      return true;
    } catch (MalformedURLException | IllegalArgumentException e) {
      return false;
    }
  }

  private void appendSourceCall(CodeBlock.Builder call, SourceEntry entry) {
    String method = entry.methodName();
    if (entry.kind() == SourceKind.FILE || entry.kind() == SourceKind.DIRECTORY) {
      call.add(".$L($T.of($S))", method, Path.class, entry.location());
    } else if (entry.kind() == SourceKind.URL) {
      call.add(".$L($T.create($S))", method, URI.class, entry.location());
    } else {
      call.add(".$L($S)", method, entry.location());
    }
  }

  private static CodeBlock emitDurationLiteral(Duration duration) {
    if (duration.toNanosPart() == 0) {
      return CodeBlock.of("$T.ofSeconds($LL)", Duration.class, duration.toSeconds());
    }
    long nanos = duration.toNanos();
    if (nanos % 1_000_000L == 0) {
      return CodeBlock.of("$T.ofMillis($LL)", Duration.class, duration.toMillis());
    }
    return CodeBlock.of("$T.ofNanos($LL)", Duration.class, nanos);
  }

  private void reportError(String message, Element element) {
    Objects.requireNonNull(processingEnv)
        .getMessager()
        .printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  private enum SourceKind {
    FILE("file", "optionalFile"),
    DIRECTORY("directory", "optionalDirectory"),
    CLASSPATH("classpath", "optionalClasspath"),
    URL("url", "optionalUrl");

    private final String requiredMethod;
    private final String optionalMethod;

    SourceKind(String requiredMethod, String optionalMethod) {
      this.requiredMethod = requiredMethod;
      this.optionalMethod = optionalMethod;
    }

    String methodName(boolean optional) {
      return optional ? optionalMethod : requiredMethod;
    }
  }

  private record SourceSpec(SourceKind kind, String location) {}

  private record SourceEntry(SourceKind kind, String location, boolean optional) {
    String methodName() {
      return kind.methodName(optional);
    }
  }
}
