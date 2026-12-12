package io.kestrel.aot.core;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.tools.StandardLocation;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/**
 * Generates {@code *_RouteProvider} fields, constructors, and controller initialization code so
 * {@link RouteAnnotationExtension} stays concise.
 */
final class RouteProviderHeaderCodegen {

  record ConstructorBuilders(
      MethodSpec.@Nullable Builder noArgCtor,
      MethodSpec.Builder primaryCtor,
      MethodSpec.Builder hoistedInit,
      Map<String, String> collaboratorFields) {}

  private RouteProviderHeaderCodegen() {}

  static ConstructorBuilders prepareConstructors(
      TypeSpec.Builder typeBuilder,
      TypeName controllerType,
      boolean hasBeanDeps,
      List<TypeElement> collaborators) {
    typeBuilder.addField(
        FieldSpec.builder(controllerType, "injectedController", Modifier.PRIVATE, Modifier.FINAL)
            .build());
    MethodSpec.Builder noArgCtor = null;
    if (!hasBeanDeps && collaborators.isEmpty()) {
      noArgCtor =
          MethodSpec.constructorBuilder()
              .addModifiers(Modifier.PUBLIC)
              .addStatement("this.injectedController = null");
    }
    MethodSpec.Builder ctor =
        MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(controllerType, "controller")
            .addStatement(
                "this.injectedController = $T.requireNonNull(controller, $S)",
                Objects.class,
                "controller must not be null");
    Map<String, String> collaboratorFields = new HashMap<>();
    for (int i = 0; i < collaborators.size(); i++) {
      TypeElement collab = collaborators.get(i);
      String fieldName = "guardBean" + i;
      TypeName collabType = TypeName.get(collab.asType());
      typeBuilder.addField(
          FieldSpec.builder(collabType, fieldName, Modifier.PRIVATE, Modifier.FINAL).build());
      ctor.addParameter(collabType, fieldName)
          .addStatement(
              "this.$L = $T.requireNonNull($L, $S)",
              fieldName,
              Objects.class,
              fieldName,
              fieldName + " must not be null");
      collaboratorFields.put(collab.getQualifiedName().toString(), "this." + fieldName);
    }
    return new ConstructorBuilders(
        noArgCtor, ctor, MethodSpec.constructorBuilder(), Map.copyOf(collaboratorFields));
  }

  static void finishConstructors(TypeSpec.Builder typeBuilder, ConstructorBuilders builders) {
    CodeBlock hoistedCode = builders.hoistedInit().build().code();
    if (!hoistedCode.isEmpty()) {
      builders.primaryCtor().addCode(hoistedCode);
    }
    MethodSpec.Builder noArgCtor = builders.noArgCtor();
    if (noArgCtor != null) {
      if (!hoistedCode.isEmpty()) {
        noArgCtor.addCode(hoistedCode);
      }
      typeBuilder.addMethod(noArgCtor.build());
    }
    typeBuilder.addMethod(builders.primaryCtor().build());
  }

  static void emitControllerResolution(
      TypeSpec.Builder typeBuilder,
      MethodSpec.Builder configureMethod,
      TypeElement controller,
      List<? extends VariableElement> ctorParams,
      boolean hasBeanDeps,
      ProcessingEnvironment env) {
    if (hasBeanDeps) {
      configureMethod.addStatement("var controller = this.injectedController");
      return;
    }
    if (ctorParams.isEmpty()) {
      configureMethod.addStatement(
          "var controller = this.injectedController != null ? this.injectedController : new $T()",
          controller);
      return;
    }
    MethodSpec.Builder createCtrl =
        MethodSpec.methodBuilder("createController")
            .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
            .returns(TypeName.get(controller.asType()))
            .addParameter(ConfigCodegen.CONFIG_CLASS, "startupConfig");
    ConfigCodegen.emitControllerInstantiation(
        createCtrl, controller, ctorParams, "startupConfig", env);
    createCtrl.addStatement("return controller");
    typeBuilder.addMethod(createCtrl.build());
    configureMethod.addStatement(
        "var controller = this.injectedController != null"
            + " ? this.injectedController : createController(startupConfig)");
  }

  static MethodSpec buildNoArgConfigureForwarder(ClassName routerClass) {
    return MethodSpec.methodBuilder("configure")
        .addAnnotation(Override.class)
        .addModifiers(Modifier.PUBLIC)
        .addParameter(routerClass, "router")
        .addStatement("configure(router, $T.load())", ConfigCodegen.CONFIG_CLASS)
        .build();
  }

  static List<VariableElement> collectStartupRouteConfigParams(List<ExecutableElement> methods) {
    List<VariableElement> params = new ArrayList<>();
    for (ExecutableElement method : methods) {
      for (VariableElement param : method.getParameters()) {
        if (ConfigCodegen.isConfigRecordParam(param)) {
          params.add(param);
        }
      }
    }
    return params;
  }

  static Map<VariableElement, String> bindStartupRouteConfigParams(
      MethodSpec.Builder configureMethod,
      List<VariableElement> routeConfigParams,
      ProcessingEnvironment env) {
    Map<VariableElement, String> bound = new HashMap<>();
    if (routeConfigParams.isEmpty()) {
      return bound;
    }
    CodeBlock.Builder body = CodeBlock.builder();
    for (int i = 0; i < routeConfigParams.size(); i++) {
      VariableElement param = routeConfigParams.get(i);
      String varName = "routeCfg" + i;
      ConfigCodegen.emitRecordRead(body, varName, "startupConfig", param, env);
      bound.put(param, varName);
    }
    configureMethod.addCode(body.build());
    return bound;
  }

  static void writeServiceFile(ProcessingEnvironment env, List<String> classes) throws IOException {
    var file =
        env.getFiler()
            .createResource(
                StandardLocation.CLASS_OUTPUT, "", "META-INF/services/io.kestrel.RouteProvider");
    try (Writer w = file.openWriter()) {
      for (String s : classes) {
        w.write(s + "\n");
      }
    }
  }
}
