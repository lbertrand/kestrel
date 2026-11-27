package io.kestrel.aot.features.jdbc;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.PrimitiveType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.features.jdbc.RepositoryAotExtension.BoundArg;
import io.kestrel.aot.features.jdbc.RepositoryAotExtension.CrudSpec;
import io.kestrel.aot.features.jdbc.RepositoryAotExtension.IdInfo;
import io.kestrel.aot.features.jdbc.RepositoryAotExtension.RepoMethodSpec;
import io.kestrel.aot.features.jdbc.RepositoryAotExtension.ReturnKind;
import io.kestrel.aot.features.jdbc.RepositoryAotExtension.ReturnSpec;
import io.kestrel.aot.features.jdbc.RepositoryAotExtension.SqlKind;
import io.kestrel.aot.features.jdbc.SqlStatementParser.ParsedSql;
import io.kestrel.aot.features.jdbc.SqlStatementParser.SqlPlaceholder;
import io.kestrel.aot.jdbc.Delete;
import io.kestrel.aot.jdbc.Id;
import io.kestrel.aot.jdbc.Insert;
import io.kestrel.aot.jdbc.Query;
import io.kestrel.aot.jdbc.RowMapped;
import io.kestrel.aot.jdbc.Table;
import io.kestrel.aot.jdbc.Update;

import org.jspecify.annotations.Nullable;

/**
 * Validates {@code @Table}, {@code @Id}, {@code CrudRepository}, and {@code @Repository} methods.
 */
final class RepositorySpecAnalyzer {

  private final ProcessingEnvironment env;

  RepositorySpecAnalyzer(ProcessingEnvironment env) {
    this.env = env;
  }

  @Nullable IdInfo validateIdComponents(TypeElement recordType) {
    List<RecordComponentElement> idComponents = new ArrayList<>();
    for (RecordComponentElement comp : recordType.getRecordComponents()) {
      if (comp.getAnnotation(Id.class) != null) {
        idComponents.add(comp);
      }
    }
    if (idComponents.size() > 1) {
      error(
          recordType,
          "@Table record '" + recordType.getSimpleName() + "' may have at most one @Id");
      return null;
    }
    if (idComponents.isEmpty()) {
      return null;
    }
    RecordComponentElement idComp = idComponents.getFirst();
    Id idAnn = idComp.getAnnotation(Id.class);
    if (idAnn.generated() && !isNumericGeneratedId(idComp.asType())) {
      error(
          idComp,
          "@Id(generated = true) requires int, Integer, long, or Long on '"
              + idComp.getSimpleName()
              + "'");
      return null;
    }
    return new IdInfo(idComp, idAnn.generated());
  }

  @Nullable CrudSpec resolveCrudSpec(TypeElement iface) {
    for (TypeMirror superIface : iface.getInterfaces()) {
      if (superIface instanceof DeclaredType dt
          && dt.asElement() instanceof TypeElement superTe
          && RepositoryAotExtension.CRUD_REPO_FQN.equals(superTe.getQualifiedName().toString())) {
        return validateCrudSuperInterface(iface, dt);
      }
    }
    return null;
  }

  private CrudSpec validateCrudSuperInterface(TypeElement iface, DeclaredType dt) {
    if (dt.getTypeArguments().size() != 2) {
      error(iface, "CrudRepository must specify <Entity, ID> type arguments");
      return CrudSpec.invalid();
    }
    TypeMirror entityMirror = dt.getTypeArguments().get(0);
    TypeMirror idMirror = dt.getTypeArguments().get(1);
    if (!JdbcBoundaryValidator.validateNoMediaTypes(
            entityMirror, iface, "CrudRepository entity type", env)
        || !JdbcBoundaryValidator.validateNoMediaTypes(
            idMirror, iface, "CrudRepository ID type", env)) {
      return CrudSpec.invalid();
    }
    TypeElement entityTe = extractTableRecord(entityMirror);
    if (entityTe == null) {
      error(iface, "CrudRepository entity must be a @RowMapped @Table record: " + entityMirror);
      return CrudSpec.invalid();
    }
    IdInfo idInfo = validateIdComponents(entityTe);
    if (idInfo == null) {
      error(entityTe, "@Table record used with CrudRepository must declare an @Id component");
      return CrudSpec.invalid();
    }
    if (entityTe.getRecordComponents().size() < 2) {
      error(
          entityTe,
          "@Table record used with CrudRepository must declare at least one non-@Id column");
      return CrudSpec.invalid();
    }
    if (!isCompatibleIdType(idInfo.component().asType(), idMirror)) {
      error(
          iface,
          "CrudRepository ID type "
              + idMirror
              + " does not match @Id component type "
              + idInfo.component().asType());
      return CrudSpec.invalid();
    }
    return new CrudSpec(true, entityTe, entityTe.getAnnotation(Table.class).value().trim(), idInfo);
  }

  private @Nullable TypeElement extractTableRecord(TypeMirror entityMirror) {
    if (!(entityMirror instanceof DeclaredType entityDt)
        || !(entityDt.asElement() instanceof TypeElement entityTe)) {
      return null;
    }
    if (entityTe.getKind() != ElementKind.RECORD
        || entityTe.getAnnotation(Table.class) == null
        || entityTe.getAnnotation(RowMapped.class) == null) {
      return null;
    }
    return entityTe;
  }

  boolean isWithTransactionMethod(ExecutableElement exec, TypeElement repoIface) {
    if (!"with".equals(exec.getSimpleName().toString())
        || exec.getParameters().size() != 1
        || hasAnySqlAnnotation(exec)) {
      return false;
    }
    VariableElement param = exec.getParameters().getFirst();
    return RepositoryAotExtension.TX_FQN.equals(param.asType().toString())
        && env.getTypeUtils().isSameType(exec.getReturnType(), repoIface.asType());
  }

  @Nullable RepoMethodSpec analyzeMethod(ExecutableElement method) {
    if (!validateMethodBoundary(method)) {
      return null;
    }
    SqlVerbInfo verb = resolveSqlVerb(method);
    if (verb == null) {
      return null;
    }
    VariableElement txParam = findTransactionParam(method);
    List<VariableElement> bindParams =
        method.getParameters().stream()
            .filter(p -> !java.util.Objects.equals(p, txParam))
            .<VariableElement>map(p -> p)
            .toList();

    ParsedSql parsed;
    try {
      parsed = SqlStatementParser.parse(verb.sql());
    } catch (IllegalArgumentException e) {
      error(method, e.getMessage() != null ? e.getMessage() : "Invalid SQL syntax");
      return null;
    }

    List<BoundArg> boundArgs = resolvePlaceholders(method, parsed.placeholders(), bindParams);
    ReturnSpec returnSpec = boundArgs != null ? analyzeReturnType(method, verb) : null;
    if (boundArgs == null || returnSpec == null) {
      return null;
    }
    return new RepoMethodSpec(
        method, verb.kind(), parsed.jdbcSql(), boundArgs, txParam, returnSpec);
  }

  private boolean validateMethodBoundary(ExecutableElement method) {
    boolean ok =
        JdbcBoundaryValidator.validateNoMediaTypes(
            method.getReturnType(), method, "@Repository return type", env);
    for (VariableElement param : method.getParameters()) {
      if (!JdbcBoundaryValidator.validateNoMediaTypes(
          param.asType(), param, "@Repository parameter '" + param.getSimpleName() + "'", env)) {
        ok = false;
      }
    }
    return ok;
  }

  private @Nullable VariableElement findTransactionParam(ExecutableElement method) {
    VariableElement txParam = null;
    for (VariableElement param : method.getParameters()) {
      if (RepositoryAotExtension.TX_FQN.equals(param.asType().toString())) {
        if (txParam != null) {
          error(param, "@Repository method may declare at most one Transaction parameter");
          return null;
        }
        txParam = param;
      }
    }
    return txParam;
  }

  private @Nullable SqlVerbInfo resolveSqlVerb(ExecutableElement method) {
    List<SqlVerbInfo> found = new ArrayList<>();
    addVerb(method, Query.class, SqlKind.QUERY, found);
    addVerb(method, Insert.class, SqlKind.INSERT, found);
    addVerb(method, Update.class, SqlKind.UPDATE, found);
    addVerb(method, Delete.class, SqlKind.DELETE, found);
    if (found.size() != 1) {
      error(
          method,
          "@Repository method must declare exactly one of @Query, @Insert, @Update, or @Delete");
      return null;
    }
    SqlVerbInfo verb = found.getFirst();
    if (verb.sql().isBlank()) {
      error(method, "@" + verb.kind().name() + " SQL must not be blank");
      return null;
    }
    return verb;
  }

  private void addVerb(
      ExecutableElement method,
      Class<? extends Annotation> annClass,
      SqlKind kind,
      List<SqlVerbInfo> out) {
    Annotation ann = method.getAnnotation(annClass);
    if (ann == null) {
      return;
    }
    String sql =
        switch (ann) {
          case Query q -> q.value();
          case Insert i -> i.value();
          case Update u -> u.value();
          case Delete d -> d.value();
          default -> "";
        };
    out.add(new SqlVerbInfo(kind, sql));
  }

  private boolean hasAnySqlAnnotation(ExecutableElement method) {
    return method.getAnnotation(Query.class) != null
        || method.getAnnotation(Insert.class) != null
        || method.getAnnotation(Update.class) != null
        || method.getAnnotation(Delete.class) != null;
  }

  private @Nullable List<BoundArg> resolvePlaceholders(
      ExecutableElement method,
      List<SqlPlaceholder> placeholders,
      List<VariableElement> bindParams) {
    List<BoundArg> resolved = new ArrayList<>(placeholders.size());
    for (SqlPlaceholder ph : placeholders) {
      BoundArg arg =
          ph.componentName() != null
              ? resolveQualifiedPlaceholder(method, ph, bindParams)
              : resolveSimplePlaceholder(method, ph, bindParams);
      if (arg == null) {
        return null;
      }
      resolved.add(arg);
    }
    return resolved;
  }

  private @Nullable BoundArg resolveQualifiedPlaceholder(
      ExecutableElement method, SqlPlaceholder ph, List<VariableElement> bindParams) {
    for (VariableElement param : bindParams) {
      if (param.getSimpleName().toString().equals(ph.rootName())) {
        String componentName = java.util.Objects.requireNonNull(ph.componentName());
        if (!hasRecordComponent(param.asType(), componentName)) {
          error(
              method,
              "Record parameter '"
                  + ph.rootName()
                  + "' has no component '"
                  + ph.componentName()
                  + "' for placeholder "
                  + ph.rawToken());
          return null;
        }
        return new BoundArg(ph.rootName(), ph.componentName());
      }
    }
    error(method, "Unknown SQL placeholder " + ph.rawToken() + " in " + method.getSimpleName());
    return null;
  }

  private @Nullable BoundArg resolveSimplePlaceholder(
      ExecutableElement method, SqlPlaceholder ph, List<VariableElement> bindParams) {
    for (VariableElement param : bindParams) {
      if (param.getSimpleName().toString().equals(ph.rootName())) {
        return new BoundArg(ph.rootName(), null);
      }
    }
    List<VariableElement> recordMatches =
        bindParams.stream().filter(p -> hasRecordComponent(p.asType(), ph.rootName())).toList();
    if (recordMatches.size() == 1) {
      return new BoundArg(recordMatches.getFirst().getSimpleName().toString(), ph.rootName());
    }
    String msg =
        recordMatches.size() > 1
            ? "Ambiguous SQL placeholder " + ph.rawToken() + "; qualify as :param." + ph.rootName()
            : "Unknown SQL placeholder " + ph.rawToken() + " in " + method.getSimpleName();
    error(method, msg);
    return null;
  }

  private boolean hasRecordComponent(TypeMirror mirror, String componentName) {
    if (!(mirror instanceof DeclaredType dt)
        || !(dt.asElement() instanceof TypeElement te)
        || te.getKind() != ElementKind.RECORD) {
      return false;
    }
    return te.getRecordComponents().stream()
        .anyMatch(c -> c.getSimpleName().toString().equals(componentName));
  }

  private @Nullable ReturnSpec analyzeReturnType(ExecutableElement method, SqlVerbInfo verb) {
    TypeMirror ret = method.getReturnType();
    return switch (verb.kind()) {
      case QUERY -> analyzeQueryReturn(method, verb.sql(), ret);
      case INSERT -> analyzeInsertReturn(method, ret);
      case UPDATE, DELETE -> analyzeDmlReturn(method, ret);
    };
  }

  private @Nullable ReturnSpec analyzeQueryReturn(
      ExecutableElement method, String sql, TypeMirror ret) {
    TypeElement rowTarget = extractRowMappedTarget(ret);
    Optional<String> projError = SqlProjectionValidator.validate(sql, rowTarget);
    if (projError.isPresent()) {
      error(method, projError.get());
      return null;
    }
    if (rowTarget != null) {
      return new ReturnSpec(classifyContainerKind(ret), rowTarget, null);
    }
    if (isSupportedScalarReturn(ret)) {
      String scalarCol = SqlProjectionValidator.extractSingleScalarColumn(sql);
      if (scalarCol == null) {
        error(
            method,
            "Scalar @Query must project a single named column or 'AS <alias>' for method "
                + method.getSimpleName());
        return null;
      }
      return new ReturnSpec(ReturnKind.SCALAR, null, scalarCol);
    }
    error(
        method,
        "Unsupported @Query return type "
            + ret
            + "; expected @RowMapped record (T, List<T>, Optional<T>) or scalar");
    return null;
  }

  private @Nullable ReturnSpec analyzeInsertReturn(ExecutableElement method, TypeMirror ret) {
    if (ret.getKind() == TypeKind.LONG
        || ret.getKind() == TypeKind.INT
        || ret.getKind() == TypeKind.VOID
        || "java.util.OptionalLong".equals(ret.toString())) {
      return new ReturnSpec(ReturnKind.DML, null, null);
    }
    error(
        method,
        "Unsupported @Insert return type " + ret + "; expected long, OptionalLong, int, or void");
    return null;
  }

  private @Nullable ReturnSpec analyzeDmlReturn(ExecutableElement method, TypeMirror ret) {
    if (ret.getKind() == TypeKind.INT
        || ret.getKind() == TypeKind.BOOLEAN
        || ret.getKind() == TypeKind.VOID) {
      return new ReturnSpec(ReturnKind.DML, null, null);
    }
    error(
        method,
        "Unsupported @Update/@Delete return type " + ret + "; expected int, boolean, or void");
    return null;
  }

  private @Nullable TypeElement extractRowMappedTarget(TypeMirror mirror) {
    if (!(mirror instanceof DeclaredType dt) || !(dt.asElement() instanceof TypeElement te)) {
      return null;
    }
    String qn = te.getQualifiedName().toString();
    if (("java.util.List".equals(qn) || "java.util.Optional".equals(qn))
        && dt.getTypeArguments().size() == 1) {
      TypeMirror inner = dt.getTypeArguments().getFirst();
      if (inner instanceof DeclaredType innerDt
          && innerDt.asElement() instanceof TypeElement innerTe
          && innerTe.getAnnotation(RowMapped.class) != null) {
        return innerTe;
      }
      return null;
    }
    return te.getAnnotation(RowMapped.class) != null ? te : null;
  }

  private ReturnKind classifyContainerKind(TypeMirror mirror) {
    String qn = ((TypeElement) ((DeclaredType) mirror).asElement()).getQualifiedName().toString();
    if ("java.util.List".equals(qn)) {
      return ReturnKind.ROW_LIST;
    }
    if ("java.util.Optional".equals(qn)) {
      return ReturnKind.ROW_OPTIONAL;
    }
    return ReturnKind.ROW_SINGLE;
  }

  private boolean isSupportedScalarReturn(TypeMirror ret) {
    return switch (ret.getKind()) {
      case LONG, INT, BOOLEAN -> true;
      default ->
          switch (ret.toString()) {
            case "java.lang.String",
                "java.util.OptionalLong",
                "java.util.Optional<java.lang.String>",
                "java.util.Optional<java.lang.Long>",
                "java.util.Optional<java.lang.Integer>" ->
                true;
            default -> false;
          };
    };
  }

  private boolean isCompatibleIdType(TypeMirror componentType, TypeMirror idType) {
    TypeMirror comparable =
        componentType.getKind().isPrimitive()
            ? env.getTypeUtils().boxedClass((PrimitiveType) componentType).asType()
            : componentType;
    return env.getTypeUtils().isSameType(comparable, idType);
  }

  private boolean isNumericGeneratedId(TypeMirror type) {
    return type.getKind() == TypeKind.LONG
        || type.getKind() == TypeKind.INT
        || "java.lang.Long".equals(type.toString())
        || "java.lang.Integer".equals(type.toString());
  }

  private void error(Element element, String message) {
    env.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  private record SqlVerbInfo(SqlKind kind, String sql) {}
}
