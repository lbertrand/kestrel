package io.kestrel.aot.features.jdbc;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.features.jdbc.RepositoryAotExtension.BoundArg;
import io.kestrel.aot.features.jdbc.RepositoryAotExtension.RepoMethodSpec;
import io.kestrel.aot.features.jdbc.RepositoryAotExtension.RepoSpec;
import io.kestrel.aot.features.jdbc.RepositoryAotExtension.ReturnSpec;
import io.kestrel.aot.features.jdbc.RepositoryAotExtension.SqlKind;
import io.kestrel.aot.support.ElementSupport;

import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterSpec;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;

/** Generates {@code *_Impl} {@code @Singleton} classes for {@code @Repository} interfaces. */
final class RepositoryClassGenerator {

  private static final ClassName DATABASE_CLASS = ClassName.get("io.kestrel.jdbc", "Database");
  private static final ClassName QUERY_OPS_CLASS =
      ClassName.get("io.kestrel.jdbc", "QueryOperations");
  private static final ClassName TX_CLASS = ClassName.get("io.kestrel.jdbc", "Transaction");
  private static final ClassName DB_EXCEPTION_CLASS =
      ClassName.get("io.kestrel.jdbc", "DatabaseException");
  private static final ClassName SINGLETON_ANN =
      ClassName.get("io.kestrel.aot.annotations", "Singleton");
  private static final ClassName INJECT_ANN = ClassName.get("io.kestrel.aot.annotations", "Inject");
  private static final ClassName NAMED_ANN = ClassName.get("io.kestrel.aot.annotations", "Named");

  private final ProcessingEnvironment processingEnv;

  RepositoryClassGenerator(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  JavaFile generate(RepoSpec spec) {
    TypeElement iface = spec.interfaceType();
    String pkg = processingEnv.getElementUtils().getPackageOf(iface).getQualifiedName().toString();
    ClassName implClass = ClassName.get(pkg, ElementSupport.enclosingSafeName(iface, "_Impl"));

    TypeSpec.Builder typeBuilder =
        TypeSpec.classBuilder(implClass.simpleName())
            .addAnnotation(ElementSupport.generatedAnnotation())
            .addAnnotation(SINGLETON_ANN)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(TypeName.get(iface.asType()))
            .addField(QUERY_OPS_CLASS, "operations", Modifier.PRIVATE, Modifier.FINAL);

    addConstructorsAndWith(typeBuilder, implClass, spec.overridesWith(), spec.databaseQualifier());
    if (spec.crudSpec() != null) {
      CrudMethodGenerator.emitCrudMethods(typeBuilder, spec.crudSpec(), processingEnv);
    }
    int idx = 0;
    for (RepoMethodSpec methodSpec : spec.methods()) {
      emitCustomMethod(typeBuilder, methodSpec, idx++);
    }
    return JavaFile.builder(pkg, typeBuilder.build()).build();
  }

  private void addConstructorsAndWith(
      TypeSpec.Builder typeBuilder,
      ClassName implClass,
      boolean overridesWith,
      @org.jspecify.annotations.Nullable String databaseQualifier) {
    ParameterSpec.Builder dbParam = ParameterSpec.builder(DATABASE_CLASS, "database");
    if (databaseQualifier != null) {
      dbParam.addAnnotation(
          AnnotationSpec.builder(NAMED_ANN).addMember("value", "$S", databaseQualifier).build());
    }
    typeBuilder.addMethod(
        MethodSpec.constructorBuilder()
            .addAnnotation(INJECT_ANN)
            .addModifiers(Modifier.PUBLIC)
            .addParameter(dbParam.build())
            .addStatement("this(($T) database)", QUERY_OPS_CLASS)
            .build());
    typeBuilder.addMethod(
        MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(QUERY_OPS_CLASS, "operations")
            .addStatement(
                "this.operations = $T.requireNonNull(operations, $S)",
                Objects.class,
                "operations must not be null")
            .build());
    MethodSpec.Builder withBuilder =
        MethodSpec.methodBuilder("with")
            .addModifiers(Modifier.PUBLIC)
            .returns(implClass)
            .addParameter(TX_CLASS, "transaction")
            .addStatement(
                "return new $T($T.requireNonNull(transaction, $S))",
                implClass,
                Objects.class,
                "transaction must not be null");
    if (overridesWith) {
      withBuilder.addAnnotation(Override.class);
    }
    typeBuilder.addMethod(withBuilder.build());
  }

  private void emitCustomMethod(TypeSpec.Builder typeBuilder, RepoMethodSpec spec, int index) {
    String sqlConst =
        "SQL_" + spec.method().getSimpleName().toString().toUpperCase(Locale.ROOT) + "_" + index;
    typeBuilder.addField(
        FieldSpec.builder(String.class, sqlConst, Modifier.PRIVATE, Modifier.STATIC, Modifier.FINAL)
            .initializer("$S", spec.jdbcSql())
            .build());

    MethodSpec.Builder mb =
        MethodSpec.methodBuilder(spec.method().getSimpleName().toString())
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(TypeName.get(spec.method().getReturnType()).withoutAnnotations());

    for (VariableElement param : spec.method().getParameters()) {
      mb.addParameter(
          ParameterSpec.builder(
                  TypeName.get(param.asType()).withoutAnnotations(),
                  param.getSimpleName().toString())
              .build());
    }

    String opsTarget =
        spec.txParam() != null ? spec.txParam().getSimpleName().toString() : "this.operations";
    CodeBlock argsCode = buildArgsCode(spec.boundArgs());
    emitMethodBody(mb, spec, sqlConst, opsTarget, argsCode);
    typeBuilder.addMethod(mb.build());
  }

  private CodeBlock buildArgsCode(List<BoundArg> boundArgs) {
    List<CodeBlock> parts = new ArrayList<>(boundArgs.size());
    for (BoundArg arg : boundArgs) {
      if (arg.componentName() != null) {
        parts.add(CodeBlock.of("$L.$L()", arg.paramName(), arg.componentName()));
      } else {
        parts.add(CodeBlock.of("$L", arg.paramName()));
      }
    }
    CodeBlock.Builder cb = CodeBlock.builder();
    for (int i = 0; i < parts.size(); i++) {
      cb.add(", ").add(parts.get(i));
    }
    return cb.build();
  }

  private void emitMethodBody(
      MethodSpec.Builder mb,
      RepoMethodSpec spec,
      String sqlConst,
      String opsTarget,
      CodeBlock argsCode) {
    ReturnSpec ret = spec.returnSpec();
    if (spec.kind() == SqlKind.QUERY) {
      emitQueryBody(mb, spec.method().getReturnType(), ret, sqlConst, opsTarget, argsCode);
    } else if (spec.kind() == SqlKind.INSERT) {
      emitInsertBody(mb, spec.method().getReturnType(), sqlConst, opsTarget, argsCode);
    } else {
      emitDmlBody(mb, spec.method().getReturnType(), sqlConst, opsTarget, argsCode);
    }
  }

  private void emitQueryBody(
      MethodSpec.Builder mb,
      TypeMirror retType,
      ReturnSpec ret,
      String sqlConst,
      String opsTarget,
      CodeBlock argsCode) {
    switch (ret.kind()) {
      case ROW_LIST -> {
        ClassName mapper =
            RowMapperClassGenerator.mapperClassName(
                processingEnv, java.util.Objects.requireNonNull(ret.rowMappedTarget()));
        mb.addStatement(
            "return $L.query($L, $T.INSTANCE$L)", opsTarget, sqlConst, mapper, argsCode);
      }
      case ROW_OPTIONAL -> {
        ClassName mapper =
            RowMapperClassGenerator.mapperClassName(
                processingEnv, java.util.Objects.requireNonNull(ret.rowMappedTarget()));
        mb.addStatement(
            "return $L.queryOne($L, $T.INSTANCE$L)", opsTarget, sqlConst, mapper, argsCode);
      }
      case ROW_SINGLE -> {
        ClassName mapper =
            RowMapperClassGenerator.mapperClassName(
                processingEnv, java.util.Objects.requireNonNull(ret.rowMappedTarget()));
        mb.addStatement(
            "return $L.queryOne($L, $T.INSTANCE$L).orElseThrow(() -> new $T($S))",
            opsTarget,
            sqlConst,
            mapper,
            argsCode,
            DB_EXCEPTION_CLASS,
            "Expected one row, but query returned none");
      }
      case SCALAR ->
          emitScalarQuery(
              mb,
              retType,
              java.util.Objects.requireNonNull(ret.scalarColumn()),
              sqlConst,
              opsTarget,
              argsCode);
      default -> throw new IllegalStateException("Unexpected query return kind: " + ret.kind());
    }
  }

  private void emitScalarQuery(
      MethodSpec.Builder mb,
      TypeMirror retType,
      String col,
      String sqlConst,
      String opsTarget,
      CodeBlock argsCode) {
    if ("java.util.OptionalLong".equals(retType.toString())) {
      mb.addStatement(
          "return $L.queryOne($L, kestrelRow -> kestrelRow.getNullableLong($S)$L)"
              + ".map($T::of).orElseGet($T::empty)",
          opsTarget,
          sqlConst,
          col,
          argsCode,
          java.util.OptionalLong.class,
          java.util.OptionalLong.class);
      return;
    }
    if (retType.toString().startsWith("java.util.Optional<")) {
      String reader =
          switch (retType.toString()) {
            case "java.util.Optional<java.lang.Long>" -> "getNullableLong";
            case "java.util.Optional<java.lang.Integer>" -> "getNullableInt";
            default -> "getString";
          };
      mb.addStatement(
          "return $L.queryOne($L, kestrelRow -> kestrelRow.$L($S)$L)",
          opsTarget,
          sqlConst,
          reader,
          col,
          argsCode);
      return;
    }
    String reader =
        switch (retType.getKind()) {
          case LONG -> "getLong";
          case INT -> "getInt";
          case BOOLEAN -> "getBoolean";
          default -> "getString";
        };
    mb.addStatement(
        "return $L.queryOne($L, kestrelRow -> kestrelRow.$L($S)$L).orElseThrow(() -> new $T($S))",
        opsTarget,
        sqlConst,
        reader,
        col,
        argsCode,
        DB_EXCEPTION_CLASS,
        "Expected scalar result, but query returned no rows");
  }

  private void emitInsertBody(
      MethodSpec.Builder mb,
      TypeMirror retType,
      String sqlConst,
      String opsTarget,
      CodeBlock argsCode) {
    if (retType.getKind() == TypeKind.LONG) {
      mb.addStatement(
          "return $L.insertAndReturnKey($L$L).orElseThrow(() -> new $T($S))",
          opsTarget,
          sqlConst,
          argsCode,
          DB_EXCEPTION_CLASS,
          "Insert did not return a generated key");
    } else if ("java.util.OptionalLong".equals(retType.toString())) {
      mb.addStatement("return $L.insertAndReturnKey($L$L)", opsTarget, sqlConst, argsCode);
    } else if (retType.getKind() == TypeKind.INT) {
      mb.addStatement("return $L.update($L$L)", opsTarget, sqlConst, argsCode);
    } else {
      mb.addStatement("$L.update($L$L)", opsTarget, sqlConst, argsCode);
    }
  }

  private void emitDmlBody(
      MethodSpec.Builder mb,
      TypeMirror retType,
      String sqlConst,
      String opsTarget,
      CodeBlock argsCode) {
    if (retType.getKind() == TypeKind.INT) {
      mb.addStatement("return $L.update($L$L)", opsTarget, sqlConst, argsCode);
    } else if (retType.getKind() == TypeKind.BOOLEAN) {
      mb.addStatement("return $L.update($L$L) > 0", opsTarget, sqlConst, argsCode);
    } else {
      mb.addStatement("$L.update($L$L)", opsTarget, sqlConst, argsCode);
    }
  }
}
