package io.kestrel.aot.features.jdbc;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.features.jdbc.RepositoryAotExtension.CrudSpec;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;

/** Emits static-SQL {@code CrudRepository<T, ID>} methods for {@code @Table} records. */
final class CrudMethodGenerator {

  private static final ClassName DB_EXCEPTION_CLASS =
      ClassName.get("io.kestrel.jdbc", "DatabaseException");

  private CrudMethodGenerator() {}

  static void emitCrudMethods(
      TypeSpec.Builder typeBuilder, CrudSpec crud, ProcessingEnvironment env) {
    TypeElement entity = Objects.requireNonNull(crud.entityType());
    String table = Objects.requireNonNull(crud.tableName());
    var idInfo = Objects.requireNonNull(crud.idInfo());
    RecordComponentElement idComp = idInfo.component();
    String idCol = RowMapperClassGenerator.resolveColumnName(idComp);
    boolean idGenerated = idInfo.generated();

    List<? extends RecordComponentElement> allComponents = entity.getRecordComponents();
    List<RecordComponentElement> nonIdComponents =
        allComponents.stream()
            .filter(c -> !c.equals(idComp))
            .<RecordComponentElement>map(c -> c)
            .toList();

    String allCols =
        allComponents.stream()
            .map(RowMapperClassGenerator::resolveColumnName)
            .collect(Collectors.joining(", "));
    List<? extends RecordComponentElement> insertComponents =
        idGenerated ? nonIdComponents : allComponents;
    String insertCols =
        insertComponents.stream()
            .map(RowMapperClassGenerator::resolveColumnName)
            .collect(Collectors.joining(", "));
    String insertPlaceholders =
        insertComponents.stream().map(c -> "?").collect(Collectors.joining(", "));
    String updateAssignments =
        nonIdComponents.stream()
            .map(c -> RowMapperClassGenerator.resolveColumnName(c) + " = ?")
            .collect(Collectors.joining(", "));

    addSqlConstants(
        typeBuilder, table, idCol, allCols, insertCols, insertPlaceholders, updateAssignments);

    TypeName entityType = TypeName.get(entity.asType());
    TypeName idType = TypeName.get(idComp.asType()).box();
    ClassName mapper = RowMapperClassGenerator.mapperClassName(env, entity);

    emitFindById(typeBuilder, entityType, idType, mapper);
    emitFindAll(typeBuilder, entityType, mapper);
    emitInsert(typeBuilder, entityType, allComponents, insertComponents, idComp, idGenerated);
    emitUpdate(typeBuilder, entityType, nonIdComponents, idComp);
    emitDeleteById(typeBuilder, idType);
    emitExistsById(typeBuilder, idType);
    emitCount(typeBuilder);
  }

  private static void addSqlConstants(
      TypeSpec.Builder tb,
      String table,
      String idCol,
      String allCols,
      String insertCols,
      String insertPlaceholders,
      String updateAssignments) {
    addSqlField(
        tb, "CRUD_FIND_BY_ID", "SELECT " + allCols + " FROM " + table + " WHERE " + idCol + " = ?");
    addSqlField(tb, "CRUD_FIND_ALL", "SELECT " + allCols + " FROM " + table + " ORDER BY " + idCol);
    addSqlField(
        tb,
        "CRUD_INSERT",
        "INSERT INTO " + table + " (" + insertCols + ") VALUES (" + insertPlaceholders + ")");
    addSqlField(
        tb,
        "CRUD_UPDATE",
        "UPDATE " + table + " SET " + updateAssignments + " WHERE " + idCol + " = ?");
    addSqlField(tb, "CRUD_DELETE_BY_ID", "DELETE FROM " + table + " WHERE " + idCol + " = ?");
    addSqlField(
        tb, "CRUD_EXISTS_BY_ID", "SELECT 1 AS found FROM " + table + " WHERE " + idCol + " = ?");
    addSqlField(tb, "CRUD_COUNT", "SELECT COUNT(*) AS row_count FROM " + table);
  }

  private static void addSqlField(TypeSpec.Builder tb, String name, String sql) {
    tb.addField(
        FieldSpec.builder(String.class, name, Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .initializer("$S", sql)
            .build());
  }

  private static void emitFindById(
      TypeSpec.Builder tb, TypeName entityType, TypeName idType, ClassName mapper) {
    tb.addMethod(
        MethodSpec.methodBuilder("findById")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(ParameterizedTypeName.get(ClassName.get(Optional.class), entityType))
            .addParameter(idType, "id")
            .addStatement("return operations.queryOne(CRUD_FIND_BY_ID, $T.INSTANCE, id)", mapper)
            .build());
  }

  private static void emitFindAll(TypeSpec.Builder tb, TypeName entityType, ClassName mapper) {
    tb.addMethod(
        MethodSpec.methodBuilder("findAll")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(ParameterizedTypeName.get(ClassName.get(List.class), entityType))
            .addStatement("return operations.query(CRUD_FIND_ALL, $T.INSTANCE)", mapper)
            .build());
  }

  private static void emitInsert(
      TypeSpec.Builder tb,
      TypeName entityType,
      List<? extends RecordComponentElement> allComponents,
      List<? extends RecordComponentElement> insertComponents,
      RecordComponentElement idComp,
      boolean idGenerated) {
    MethodSpec.Builder mb =
        MethodSpec.methodBuilder("insert")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(entityType)
            .addParameter(entityType, "entity");

    String insertArgs =
        insertComponents.stream()
            .map(c -> "entity." + c.getSimpleName() + "()")
            .collect(Collectors.joining(", "));

    if (!idGenerated) {
      mb.addStatement("operations.update(CRUD_INSERT, $L)", insertArgs);
      mb.addStatement("return entity");
      tb.addMethod(mb.build());
      return;
    }

    mb.addStatement(
        "long generatedId = operations.insertAndReturnKey(CRUD_INSERT, $L)"
            + ".orElseThrow(() -> new $T($S))",
        insertArgs,
        DB_EXCEPTION_CLASS,
        "Insert did not return a generated key");
    String idExpr = convertGeneratedIdExpr(idComp.asType());
    List<String> ctorArgs = new ArrayList<>(allComponents.size());
    for (RecordComponentElement comp : allComponents) {
      ctorArgs.add(comp.equals(idComp) ? idExpr : "entity." + comp.getSimpleName() + "()");
    }
    mb.addStatement("return new $T($L)", entityType, String.join(", ", ctorArgs));
    tb.addMethod(mb.build());
  }

  private static String convertGeneratedIdExpr(TypeMirror idType) {
    if (idType.getKind() == TypeKind.INT || "java.lang.Integer".equals(idType.toString())) {
      return "(int) generatedId";
    }
    return "generatedId";
  }

  private static void emitUpdate(
      TypeSpec.Builder tb,
      TypeName entityType,
      List<? extends RecordComponentElement> nonIdComponents,
      RecordComponentElement idComp) {
    List<String> args = new ArrayList<>(nonIdComponents.size() + 1);
    for (RecordComponentElement comp : nonIdComponents) {
      args.add("entity." + comp.getSimpleName() + "()");
    }
    args.add("entity." + idComp.getSimpleName() + "()");
    tb.addMethod(
        MethodSpec.methodBuilder("update")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(TypeName.INT)
            .addParameter(entityType, "entity")
            .addStatement("return operations.update(CRUD_UPDATE, $L)", String.join(", ", args))
            .build());
  }

  private static void emitDeleteById(TypeSpec.Builder tb, TypeName idType) {
    tb.addMethod(
        MethodSpec.methodBuilder("deleteById")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(TypeName.INT)
            .addParameter(idType, "id")
            .addStatement("return operations.update(CRUD_DELETE_BY_ID, id)")
            .build());
  }

  private static void emitExistsById(TypeSpec.Builder tb, TypeName idType) {
    tb.addMethod(
        MethodSpec.methodBuilder("existsById")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(TypeName.BOOLEAN)
            .addParameter(idType, "id")
            .addStatement(
                "return operations.queryOne(CRUD_EXISTS_BY_ID, row -> Boolean.TRUE, id).isPresent()")
            .build());
  }

  private static void emitCount(TypeSpec.Builder tb) {
    tb.addMethod(
        MethodSpec.methodBuilder("count")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(TypeName.LONG)
            .addStatement(
                "return operations.queryOne(CRUD_COUNT, row -> row.getLong($S))"
                    + ".orElseThrow(() -> new $T($S))",
                "row_count",
                DB_EXCEPTION_CLASS,
                "COUNT query returned no rows")
            .build());
  }
}
