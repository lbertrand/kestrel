package io.kestrel.aot.features.jdbc;

import java.io.IOException;
import java.io.Writer;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.FileObject;
import javax.tools.StandardLocation;

import io.kestrel.LifecycleComponent;
import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Factory;
import io.kestrel.aot.annotations.Inject;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Named;
import io.kestrel.aot.annotations.Singleton;
import io.kestrel.aot.features.jdbc.MigrationFileParser.ParseResult;
import io.kestrel.aot.features.jdbc.MigrationFileParser.ParsedMigration;
import io.kestrel.aot.jdbc.Migrations;
import io.kestrel.jdbc.Database;
import io.kestrel.jdbc.DatabaseMigrations;
import io.kestrel.jdbc.Migration;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterSpec;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link KestrelAotExtension} handling {@link Migrations}: discovers {@code
 * V<version>__<description>.sql} files at build time, validates naming/uniqueness/SQL content,
 * computes deterministic SHA-256 checksums, and generates a {@code @Singleton} {@link
 * LifecycleComponent} executing {@link DatabaseMigrations} on startup.
 */
@AutoService(KestrelAotExtension.class)
public class MigrationsAotExtension implements KestrelAotExtension {

  static final String MIGRATIONS_DIR_OPTION = "kestrel.migrations.dir";
  private static final String GENERATED_DEFAULT_PACKAGE = "io.kestrel.generated";

  private @Nullable ProcessingEnvironment processingEnv;
  private final Set<String> analyzedTypes = new HashSet<>();
  private final List<MigrationUnit> pendingUnits = new ArrayList<>();

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(Migrations.class.getName());
  }

  @Override
  public Set<String> getSupportedOptions() {
    return Set.of(MIGRATIONS_DIR_OPTION);
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element el : roundEnv.getElementsAnnotatedWith(Migrations.class)) {
      if (el instanceof TypeElement typeElement
          && analyzedTypes.add(typeElement.getQualifiedName().toString())) {
        analyzeMigrationsType(typeElement);
      }
    }
  }

  @Override
  public void generateInitial() throws IOException {
    for (MigrationUnit unit : pendingUnits) {
      if (!unit.generated) {
        unit.generated = true;
        writeLifecycleBean(unit);
        writeManifest(unit);
      }
    }
  }

  @Override
  public void generate() {}

  private void analyzeMigrationsType(TypeElement owner) {
    if (owner.getKind() != ElementKind.CLASS
        || (owner.getAnnotation(Kestrel.class) == null
            && owner.getAnnotation(Factory.class) == null)) {
      error(owner, "@Migrations must be declared on a @Kestrel or @Factory class");
      return;
    }
    Migrations ann = Objects.requireNonNull(owner.getAnnotation(Migrations.class));
    String normalizedLocation = MigrationFileParser.normalizeLocation(ann.location());
    if (normalizedLocation == null) {
      error(
          owner, "@Migrations location must be a valid non-blank relative path: " + ann.location());
      return;
    }
    if (!MigrationFileParser.isValidTableName(ann.tableName())) {
      error(owner, "@Migrations tableName is not a valid SQL identifier: " + ann.tableName());
      return;
    }
    if (!ann.database().isEmpty() && ann.database().isBlank()) {
      error(owner, "@Migrations database qualifier must not be blank");
      return;
    }

    ResolvedDirectory resolved = resolveMigrationsDir(owner, normalizedLocation);
    List<Path> sqlFiles = listSqlFiles(resolved.directory());
    if (sqlFiles.isEmpty()) {
      error(
          owner,
          "No SQL migration files found for @Migrations(location = \"" + ann.location() + "\")");
      return;
    }

    Map<Integer, ParsedMigration> byVersion = new TreeMap<>();
    boolean valid = parseAll(owner, sqlFiles, byVersion);
    if (!valid) {
      return;
    }
    pendingUnits.add(
        new MigrationUnit(
            owner,
            ann.tableName().trim(),
            ann.baselineOnEmpty(),
            ann.database().trim(),
            List.copyOf(byVersion.values()),
            resolved.manifestFile()));
  }

  private boolean parseAll(
      TypeElement owner, List<Path> sqlFiles, Map<Integer, ParsedMigration> byVersion) {
    boolean valid = true;
    for (Path file : sqlFiles) {
      ParseResult result = MigrationFileParser.parseFile(file);
      if (result.errorMessage() != null) {
        error(owner, result.errorMessage());
        valid = false;
        continue;
      }
      ParsedMigration parsed = Objects.requireNonNull(result.parsed());
      int version = parsed.migration().version();
      ParsedMigration existing = byVersion.putIfAbsent(version, parsed);
      if (existing != null) {
        error(
            owner,
            "Duplicate migration version V"
                + version
                + " found in '"
                + parsed.fileName()
                + "' and '"
                + existing.fileName()
                + "'");
        valid = false;
      }
    }
    return valid;
  }

  private ResolvedDirectory resolveMigrationsDir(TypeElement owner, String normalizedLocation) {
    ProcessingEnvironment env = requireEnv();
    String overrideDir = env.getOptions().get(MIGRATIONS_DIR_OPTION);
    if (overrideDir != null && !overrideDir.isBlank()) {
      return new ResolvedDirectory(Path.of(overrideDir.trim()).resolve(normalizedLocation), null);
    }
    try {
      String manifestPath = "META-INF/kestrel/migrations-" + owner.getSimpleName() + ".manifest";
      FileObject manifest =
          env.getFiler().createResource(StandardLocation.CLASS_OUTPUT, "", manifestPath, owner);
      URI uri = manifest.toUri();
      if ("file".equals(uri.getScheme())) {
        Path classOutputRoot = ancestor(Path.of(uri), 3);
        if (classOutputRoot != null) {
          Path compiledDir = classOutputRoot.resolve(normalizedLocation);
          if (Files.isDirectory(compiledDir)) {
            return new ResolvedDirectory(compiledDir, manifest);
          }
          Path projectRoot = ancestor(classOutputRoot, 2);
          if (projectRoot != null) {
            Path resourcesDir =
                projectRoot.resolve("src/main/resources").resolve(normalizedLocation);
            return new ResolvedDirectory(resourcesDir, manifest);
          }
        }
      }
      return new ResolvedDirectory(null, manifest);
    } catch (IOException e) {
      error(owner, "Failed to resolve @Migrations directory: " + e.getMessage());
      return new ResolvedDirectory(null, null);
    }
  }

  private static List<Path> listSqlFiles(@Nullable Path dir) {
    if (dir == null || !Files.isDirectory(dir)) {
      return List.of();
    }
    try (Stream<Path> entries = Files.list(dir)) {
      return entries
          .filter(Files::isRegularFile)
          .filter(p -> p.getFileName().toString().endsWith(".sql"))
          .sorted(Comparator.comparing(p -> p.getFileName().toString()))
          .toList();
    } catch (IOException e) {
      return List.of();
    }
  }

  private void writeLifecycleBean(MigrationUnit unit) throws IOException {
    ProcessingEnvironment env = requireEnv();
    String pkg = env.getElementUtils().getPackageOf(unit.owner).getQualifiedName().toString();
    String targetPkg = pkg.isEmpty() ? GENERATED_DEFAULT_PACKAGE : pkg;
    String className = unit.owner.getSimpleName() + "_MigrationsLifecycle";

    ParameterSpec.Builder dbParam =
        ParameterSpec.builder(ClassName.get(Database.class), "database");
    if (!unit.databaseQualifier.isEmpty()) {
      dbParam.addAnnotation(
          AnnotationSpec.builder(Named.class)
              .addMember("value", "$S", unit.databaseQualifier)
              .build());
    }

    MethodSpec ctor =
        MethodSpec.constructorBuilder()
            .addAnnotation(Inject.class)
            .addModifiers(Modifier.PUBLIC)
            .addParameter(dbParam.build())
            .addStatement("this.database = database")
            .build();

    MethodSpec startMethod =
        MethodSpec.methodBuilder("start")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addCode(buildMigrateCode(unit))
            .build();

    MethodSpec stopMethod =
        MethodSpec.methodBuilder("stop")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addParameter(Duration.class, "timeout")
            .build();

    TypeSpec type =
        TypeSpec.classBuilder(className)
            .addAnnotation(Singleton.class)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(LifecycleComponent.class)
            .addField(Database.class, "database", Modifier.PRIVATE, Modifier.FINAL)
            .addMethod(ctor)
            .addMethod(startMethod)
            .addMethod(stopMethod)
            .build();

    JavaFile.builder(targetPkg, type).build().writeTo(env.getFiler());
  }

  private CodeBlock buildMigrateCode(MigrationUnit unit) {
    CodeBlock.Builder code =
        CodeBlock.builder()
            .add("$T.builder()\n", DatabaseMigrations.class)
            .indent()
            .add(".tableName($S)\n", unit.tableName);
    if (unit.baselineOnEmpty) {
      code.add(".baselineOnEmpty(true)\n");
    }
    for (ParsedMigration parsed : unit.migrations) {
      Migration m = parsed.migration();
      code.add(
          ".add(new $T($L, $S, $S, $S))\n",
          Migration.class,
          m.version(),
          m.description(),
          m.sql(),
          m.checksum());
    }
    code.add(".build()\n.migrate(this.database);\n").unindent();
    return code.build();
  }

  private static void writeManifest(MigrationUnit unit) throws IOException {
    if (unit.manifestFile == null) {
      return;
    }
    try (Writer writer = unit.manifestFile.openWriter()) {
      for (ParsedMigration parsed : unit.migrations) {
        Migration m = parsed.migration();
        writer
            .append("V")
            .append(Integer.toString(m.version()))
            .append(' ')
            .append(m.checksum())
            .append(' ')
            .append(m.description())
            .append('\n');
      }
    }
  }

  private static @Nullable Path ancestor(Path path, int levels) {
    Path current = path;
    for (int i = 0; i < levels && current != null; i++) {
      current = current.getParent();
    }
    return current;
  }

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  private void error(Element element, String message) {
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  private record ResolvedDirectory(@Nullable Path directory, @Nullable FileObject manifestFile) {}

  private static final class MigrationUnit {
    private final TypeElement owner;
    private final String tableName;
    private final boolean baselineOnEmpty;
    private final String databaseQualifier;
    private final List<ParsedMigration> migrations;
    private final @Nullable FileObject manifestFile;
    private boolean generated;

    MigrationUnit(
        TypeElement owner,
        String tableName,
        boolean baselineOnEmpty,
        String databaseQualifier,
        List<ParsedMigration> migrations,
        @Nullable FileObject manifestFile) {
      this.owner = owner;
      this.tableName = tableName;
      this.baselineOnEmpty = baselineOnEmpty;
      this.databaseQualifier = databaseQualifier;
      this.migrations = migrations;
      this.manifestFile = manifestFile;
    }
  }
}
