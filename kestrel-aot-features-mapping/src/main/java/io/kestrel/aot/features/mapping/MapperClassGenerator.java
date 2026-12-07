package io.kestrel.aot.features.mapping;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.features.mapping.MapperModels.Collaborator;
import io.kestrel.aot.features.mapping.MapperModels.CollaboratorCallElement;
import io.kestrel.aot.features.mapping.MapperModels.ComponentBinding;
import io.kestrel.aot.features.mapping.MapperModels.ContainerKind;
import io.kestrel.aot.features.mapping.MapperModels.ContainerMethodPlan;
import io.kestrel.aot.features.mapping.MapperModels.DirectRecordElement;
import io.kestrel.aot.features.mapping.MapperModels.ElementPlan;
import io.kestrel.aot.features.mapping.MapperModels.IdentityElement;
import io.kestrel.aot.features.mapping.MapperModels.MapperSpec;
import io.kestrel.aot.features.mapping.MapperModels.MethodPlan;
import io.kestrel.aot.features.mapping.MapperModels.ParamSpec;
import io.kestrel.aot.features.mapping.MapperModels.RecordMethodPlan;
import io.kestrel.aot.features.mapping.MapperModels.SelfCallElement;
import io.kestrel.aot.support.ElementSupport;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;

/** Generates {@code <Interface>_Impl} {@code @Singleton} classes for {@link MapperSpec}. */
final class MapperClassGenerator {

  private static final ClassName SINGLETON_ANN =
      ClassName.get("io.kestrel.aot.annotations", "Singleton");
  private static final ClassName INJECT_ANN = ClassName.get("io.kestrel.aot.annotations", "Inject");

  private final ProcessingEnvironment processingEnv;

  MapperClassGenerator(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  JavaFile generate(MapperSpec spec) {
    TypeElement iface = spec.interfaceType();
    String pkg = processingEnv.getElementUtils().getPackageOf(iface).getQualifiedName().toString();
    ClassName implClass = ClassName.get(pkg, ElementSupport.enclosingSafeName(iface, "_Impl"));

    TypeSpec.Builder typeBuilder =
        TypeSpec.classBuilder(implClass.simpleName())
            .addAnnotation(ElementSupport.generatedAnnotation())
            .addAnnotation(SINGLETON_ANN)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(TypeName.get(iface.asType()));

    addFieldsAndConstructors(typeBuilder, implClass, spec.collaborators());
    for (MethodPlan plan : spec.methods()) {
      MethodSpec methodSpec =
          switch (plan) {
            case RecordMethodPlan recordPlan -> emitRecordMethod(recordPlan);
            case ContainerMethodPlan containerPlan -> emitContainerMethod(containerPlan);
          };
      typeBuilder.addMethod(methodSpec);
    }
    return JavaFile.builder(pkg, typeBuilder.build()).build();
  }

  private static void addFieldsAndConstructors(
      TypeSpec.Builder typeBuilder, ClassName implClass, List<Collaborator> collaborators) {
    if (collaborators.isEmpty()) {
      typeBuilder.addField(
          FieldSpec.builder(implClass, "INSTANCE", Modifier.PUBLIC, Modifier.STATIC, Modifier.FINAL)
              .initializer("new $T()", implClass)
              .build());
      typeBuilder.addMethod(MethodSpec.constructorBuilder().addModifiers(Modifier.PUBLIC).build());
      return;
    }
    MethodSpec.Builder ctor =
        MethodSpec.constructorBuilder().addAnnotation(INJECT_ANN).addModifiers(Modifier.PUBLIC);
    for (Collaborator collab : collaborators) {
      TypeName collabType = TypeName.get(collab.type().asType());
      typeBuilder.addField(collabType, collab.fieldName(), Modifier.PRIVATE, Modifier.FINAL);
      ctor.addParameter(collabType, collab.fieldName());
      ctor.addStatement(
          "this.$L = $T.requireNonNull($L, $S)",
          collab.fieldName(),
          Objects.class,
          collab.fieldName(),
          collab.fieldName() + " must not be null");
    }
    typeBuilder.addMethod(ctor.build());
  }

  private static MethodSpec emitRecordMethod(RecordMethodPlan plan) {
    MethodSpec.Builder mb = methodHeader(plan.method(), plan.returnType());
    for (ParamSpec param : plan.params()) {
      mb.addParameter(TypeName.get(param.type()), param.name());
    }
    if (plan.params().size() == 1) {
      ParamSpec single = plan.params().getFirst();
      if (!single.type().getKind().isPrimitive()) {
        mb.beginControlFlow("if ($L == null)", single.name());
        mb.addStatement("return null");
        mb.endControlFlow();
      }
    } else {
      for (String required : plan.requiredNonNullParams()) {
        mb.addStatement(
            "$T.requireNonNull($L, $S)", Objects.class, required, required + " must not be null");
      }
    }
    CodeBlock.Builder ret = CodeBlock.builder();
    ret.add("return new $T(", ClassName.get(plan.targetRecord()));
    List<ComponentBinding> bindings = plan.bindings();
    for (int i = 0; i < bindings.size(); i++) {
      if (i > 0) {
        ret.add(", ");
      }
      ret.add("$L", bindings.get(i).expression());
    }
    ret.add(");\n");
    mb.addCode(ret.build());
    return mb.build();
  }

  private static MethodSpec emitContainerMethod(ContainerMethodPlan plan) {
    MethodSpec.Builder mb = methodHeader(plan.method(), plan.returnType());
    mb.addParameter(TypeName.get(plan.paramType()), plan.paramName());
    if (plan.kind() == ContainerKind.OPTIONAL) {
      mb.beginControlFlow("if ($L == null || $L.isEmpty())", plan.paramName(), plan.paramName());
      mb.addStatement("return $T.empty()", Optional.class);
      mb.endControlFlow();
      mb.addStatement("var kestrelItem = $L.get()", plan.paramName());
      mb.addStatement(
          "return $T.ofNullable($L)",
          Optional.class,
          emitElementCall(plan.elementPlan(), "kestrelItem"));
      return mb.build();
    }
    boolean isList = plan.kind() == ContainerKind.LIST;
    ClassName emptyType = ClassName.get(isList ? List.class : Set.class);
    mb.beginControlFlow("if ($L == null || $L.isEmpty())", plan.paramName(), plan.paramName());
    mb.addStatement("return $T.of()", emptyType);
    mb.endControlFlow();
    if (isList) {
      mb.addStatement(
          "$T<$T> kestrelResult = new $T<>($L.size())",
          List.class,
          TypeName.get(plan.targetElemType()),
          ArrayList.class,
          plan.paramName());
    } else {
      mb.addStatement(
          "$T<$T> kestrelResult = $T.newLinkedHashSet($L.size())",
          Set.class,
          TypeName.get(plan.targetElemType()),
          LinkedHashSet.class,
          plan.paramName());
    }
    mb.beginControlFlow(
        "for ($T kestrelItem : $L)", TypeName.get(plan.sourceElemType()), plan.paramName());
    mb.addStatement("kestrelResult.add($L)", emitElementCall(plan.elementPlan(), "kestrelItem"));
    mb.endControlFlow();
    mb.addStatement(
        "return $T.$L(kestrelResult)",
        Collections.class,
        isList ? "unmodifiableList" : "unmodifiableSet");
    return mb.build();
  }

  private static CodeBlock emitElementCall(ElementPlan plan, String itemExpr) {
    return switch (plan) {
      case SelfCallElement self -> CodeBlock.of("$L($L)", self.methodName(), itemExpr);
      case CollaboratorCallElement collab ->
          CodeBlock.of("this.$L.$L($L)", collab.fieldName(), collab.methodName(), itemExpr);
      case IdentityElement ignored -> CodeBlock.of("$L", itemExpr);
      case DirectRecordElement direct -> {
        CodeBlock.Builder call = CodeBlock.builder();
        call.add("new $T(", ClassName.get(direct.targetRecord()));
        List<ComponentBinding> bindings = direct.bindings();
        for (int i = 0; i < bindings.size(); i++) {
          if (i > 0) {
            call.add(", ");
          }
          String expr =
              bindings.get(i).expression().toString().replace("kestrelItem.", itemExpr + ".");
          call.add("$L", expr);
        }
        call.add(")");
        yield call.build();
      }
    };
  }

  private static MethodSpec.Builder methodHeader(ExecutableElement method, TypeMirror returnType) {
    return MethodSpec.methodBuilder(method.getSimpleName().toString())
        .addAnnotation(Override.class)
        .addModifiers(Modifier.PUBLIC)
        .returns(TypeName.get(returnType));
  }
}
