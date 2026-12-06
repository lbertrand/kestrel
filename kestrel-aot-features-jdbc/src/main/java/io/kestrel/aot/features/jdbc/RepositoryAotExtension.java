package io.kestrel.aot.features.jdbc;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.jdbc.Delete;
import io.kestrel.aot.jdbc.Id;
import io.kestrel.aot.jdbc.Insert;
import io.kestrel.aot.jdbc.Query;
import io.kestrel.aot.jdbc.Repository;
import io.kestrel.aot.jdbc.RowMapped;
import io.kestrel.aot.jdbc.Table;
import io.kestrel.aot.jdbc.Update;
import io.kestrel.jdbc.SqlIdentifiers;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.JavaFile;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time AOT extension generating {@code *_Impl} {@code @Singleton} JDBC repositories for
 * {@link Repository}-annotated interfaces, enforcing persistence/API boundary separation and SQL
 * projection hygiene.
 */
@AutoService(KestrelAotExtension.class)
public class RepositoryAotExtension implements KestrelAotExtension {

  static final String CRUD_REPO_FQN = "io.kestrel.jdbc.CrudRepository";
  static final String TX_FQN = "io.kestrel.jdbc.Transaction";

  private @Nullable ProcessingEnvironment processingEnv;
  private @Nullable RepositorySpecAnalyzer analyzer;

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  private RepositorySpecAnalyzer requireAnalyzer() {
    return Objects.requireNonNull(analyzer, "RepositorySpecAnalyzer not initialized");
  }

  private final Map<String, RepoSpec> pendingRepos = new LinkedHashMap<>();
  private final Set<String> generatedRepos = new HashSet<>();

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
    this.analyzer = new RepositorySpecAnalyzer(processingEnv);
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        Repository.class.getName(),
        Query.class.getName(),
        Insert.class.getName(),
        Update.class.getName(),
        Delete.class.getName(),
        Table.class.getName(),
        Id.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    validateTablesAndIds(roundEnv);
    for (Element element : roundEnv.getElementsAnnotatedWith(Repository.class)) {
      if (!(element instanceof TypeElement typeElement)) {
        continue;
      }
      String fqcn = typeElement.getQualifiedName().toString();
      if (!generatedRepos.contains(fqcn) && !pendingRepos.containsKey(fqcn)) {
        analyzeRepository(typeElement, fqcn);
      }
    }
  }

  @Override
  public void generateInitial() throws IOException {
    if (pendingRepos.isEmpty()) {
      return;
    }
    RepositoryClassGenerator generator = new RepositoryClassGenerator(requireEnv());
    for (Map.Entry<String, RepoSpec> entry : pendingRepos.entrySet()) {
      if (generatedRepos.add(entry.getKey())) {
        JavaFile file = generator.generate(entry.getValue());
        file.writeTo(requireEnv().getFiler());
      }
    }
    pendingRepos.clear();
  }

  @Override
  public void generate() {}

  private void validateTablesAndIds(RoundEnvironment roundEnv) {
    for (Element el : roundEnv.getElementsAnnotatedWith(Table.class)) {
      validateTableElement(el);
    }
    for (Element el : roundEnv.getElementsAnnotatedWith(Id.class)) {
      Element enclosing = el.getEnclosingElement();
      if (!(enclosing instanceof TypeElement te)
          || te.getKind() != ElementKind.RECORD
          || te.getAnnotation(Table.class) == null) {
        error(el, "@Id is only supported on components of a @Table record");
      }
    }
  }

  private void validateTableElement(Element el) {
    if (!(el instanceof TypeElement te) || te.getKind() != ElementKind.RECORD) {
      error(el, "@Table is only supported on public @RowMapped records");
      return;
    }
    Table table = te.getAnnotation(Table.class);
    if (table != null && table.value().isBlank()) {
      error(te, "@Table value must not be blank");
    } else if (table != null && !SqlIdentifiers.isValidTableName(table.value())) {
      error(te, "@Table value '" + table.value() + "' is not a valid SQL table name");
    }
    if (te.getAnnotation(RowMapped.class) == null) {
      error(
          te, "@Table record '" + te.getSimpleName() + "' must also be annotated with @RowMapped");
    }
    requireAnalyzer().validateIdComponents(te);
  }

  private void analyzeRepository(TypeElement iface, String fqcn) {
    if (iface.getKind() != ElementKind.INTERFACE) {
      error(iface, "@Repository can only be applied to interfaces: " + fqcn);
      return;
    }
    String databaseQualifier = extractDatabaseQualifier(iface);
    if (databaseQualifier != null && databaseQualifier.isEmpty()) {
      return;
    }
    CrudSpec crudSpec = requireAnalyzer().resolveCrudSpec(iface);
    if (crudSpec != null && !crudSpec.valid()) {
      return;
    }
    List<RepoMethodSpec> methods = new ArrayList<>();
    boolean overridesWith = false;
    boolean hasMethodErrors = false;
    for (ExecutableElement exec : abstractMethods(iface)) {
      if (requireAnalyzer().isWithTransactionMethod(exec, iface)) {
        overridesWith = true;
        continue;
      }
      RepoMethodSpec methodSpec = requireAnalyzer().analyzeMethod(exec);
      if (methodSpec == null) {
        hasMethodErrors = true;
        continue;
      }
      methods.add(methodSpec);
    }
    if (!hasMethodErrors) {
      pendingRepos.put(
          fqcn, new RepoSpec(iface, crudSpec, overridesWith, databaseQualifier, methods));
    }
  }

  private @Nullable String extractDatabaseQualifier(TypeElement iface) {
    Repository repoAnn = iface.getAnnotation(Repository.class);
    String rawDb = repoAnn != null ? repoAnn.database() : "";
    if (rawDb.isEmpty()) {
      return null;
    }
    String trimmed = rawDb.trim();
    if (trimmed.isEmpty()) {
      error(iface, "@Repository database qualifier must not be blank");
      return "";
    }
    return trimmed;
  }

  private static List<ExecutableElement> abstractMethods(TypeElement iface) {
    return iface.getEnclosedElements().stream()
        .filter(ExecutableElement.class::isInstance)
        .map(ExecutableElement.class::cast)
        .filter(exec -> !exec.isDefault() && !exec.getModifiers().contains(Modifier.STATIC))
        .toList();
  }

  private void error(Element element, String message) {
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  enum SqlKind {
    QUERY,
    INSERT,
    UPDATE,
    DELETE
  }

  enum ReturnKind {
    ROW_LIST,
    ROW_OPTIONAL,
    ROW_SINGLE,
    SCALAR,
    DML
  }

  record IdInfo(RecordComponentElement component, boolean generated) {}

  record CrudSpec(
      boolean valid,
      @Nullable TypeElement entityType,
      @Nullable String tableName,
      @Nullable IdInfo idInfo) {
    static CrudSpec invalid() {
      return new CrudSpec(false, null, null, null);
    }
  }

  record BoundArg(String paramName, @Nullable String componentName) {}

  record ReturnSpec(
      ReturnKind kind, @Nullable TypeElement rowMappedTarget, @Nullable String scalarColumn) {}

  record RepoMethodSpec(
      ExecutableElement method,
      SqlKind kind,
      String jdbcSql,
      List<BoundArg> boundArgs,
      @Nullable VariableElement txParam,
      ReturnSpec returnSpec) {}

  record RepoSpec(
      TypeElement interfaceType,
      @Nullable CrudSpec crudSpec,
      boolean overridesWith,
      @Nullable String databaseQualifier,
      List<RepoMethodSpec> methods) {}
}
