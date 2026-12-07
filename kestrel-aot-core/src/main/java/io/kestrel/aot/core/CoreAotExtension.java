package io.kestrel.aot.core;

import java.io.IOException;
import java.io.Writer;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.StandardLocation;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.core.BeanWiringPlan.LifecycleKind;
import io.kestrel.aot.core.BeanWiringPlan.WiredBean;
import io.kestrel.aot.support.ElementSupport;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import com.palantir.javapoet.TypeVariableName;
import com.palantir.javapoet.WildcardTypeName;

/**
 * The core AOT extension for Kestrel applications.
 *
 * <p>This extension processes the {@link Kestrel} annotation and generates the main application
 * bootstrap class implementing {@code KestrelApplication} with direct programmatic wiring.
 */
@AutoService(KestrelAotExtension.class)
public class CoreAotExtension implements KestrelAotExtension {

  private @org.jspecify.annotations.Nullable ProcessingEnvironment processingEnv;
  private @org.jspecify.annotations.Nullable TypeElement kestrelAppElement;
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  private ProcessingEnvironment requireEnv() {
    return java.util.Objects.requireNonNull(processingEnv);
  }

  /**
   * Returns the set of annotation types supported by this extension. In this case, only the {@link
   * Kestrel} annotation is supported.
   */
  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Collections.singleton(Kestrel.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    // Look for the @Kestrel annotation in the current round
    for (Element element : roundEnv.getElementsAnnotatedWith(Kestrel.class)) {
      if (element.getKind() == ElementKind.CLASS) {
        TypeElement kestrelAppClass = (TypeElement) element;

        // Enforce singleton application class constraint
        if (this.kestrelAppElement != null && !this.kestrelAppElement.equals(kestrelAppClass)) {
          hasErrors = true;
          requireEnv()
              .getMessager()
              .printMessage(
                  Diagnostic.Kind.ERROR,
                  "Only one class can be annotated with @Kestrel. Found multiple: "
                      + this.kestrelAppElement.getQualifiedName()
                      + " and "
                      + kestrelAppClass.getQualifiedName(),
                  element);
        }

        this.kestrelAppElement = kestrelAppClass;
        if (KestrelAotProcessor.isVerbose(requireEnv())) {
          requireEnv()
              .getMessager()
              .printMessage(
                  Diagnostic.Kind.NOTE,
                  "CoreAotExtension: Found Kestrel app class: "
                      + kestrelAppClass.getQualifiedName());
        }
      }
    }
  }

  /**
   * Generates the AOT bootstrap class for the Kestrel application.
   *
   * <p>The generated class implements {@code KestrelApplication} and delegates directly to any
   * AOT-contributed builders before exposing a {@code main} entry point.
   */
  @Override
  public void generate() throws IOException {
    generateApplication(BeanWiringPlan.empty(), List.of(), List.of());
  }

  void generateApplication(List<CodeBlock> contributions) throws IOException {
    generateApplication(BeanWiringPlan.empty(), contributions, contributions);
  }

  void generateApplication(
      BeanWiringPlan plan, List<CodeBlock> prodContributions, List<CodeBlock> testContributions)
      throws IOException {
    if (hasErrors || plan.hasErrors()) {
      return;
    }
    if (kestrelAppElement == null) {
      if (KestrelAotProcessor.isVerbose(requireEnv())) {
        requireEnv()
            .getMessager()
            .printMessage(
                Diagnostic.Kind.NOTE,
                "No @Kestrel application found, skipping main application generation.");
      }
      return;
    }

    var packageName =
        requireEnv()
            .getElementUtils()
            .getPackageOf(kestrelAppElement)
            .getQualifiedName()
            .toString();
    var generatedClassName = kestrelAppElement.getSimpleName() + "_AotApplication";
    TypeSpec appSpec =
        buildApplicationTypeSpec(
            packageName, generatedClassName, plan, prodContributions, testContributions);

    JavaFile.builder(packageName, appSpec).build().writeTo(requireEnv().getFiler());
    String appFqn =
        packageName.isEmpty() ? generatedClassName : packageName + "." + generatedClassName;
    writeApplicationServiceFile(appFqn);

    if (KestrelAotProcessor.isVerbose(requireEnv())) {
      requireEnv()
          .getMessager()
          .printMessage(
              Diagnostic.Kind.NOTE, "CoreAotExtension: Generated bootstrap class: " + appFqn);
    }
  }

  private TypeSpec buildApplicationTypeSpec(
      String packageName,
      String generatedClassName,
      BeanWiringPlan plan,
      List<CodeBlock> prodContributions,
      List<CodeBlock> testContributions) {
    var kestrel = ClassName.get("io.kestrel", "Kestrel");
    var generatedType = ClassName.get(packageName, generatedClassName);
    var createAppMethod =
        MethodSpec.methodBuilder("createApp")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(kestrel)
            .addCode(buildProdBody(kestrel, plan, prodContributions))
            .build();
    var mainApplicationClass =
        TypeSpec.classBuilder(generatedClassName)
            .addAnnotation(ElementSupport.generatedAnnotation())
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(ClassName.get("io.kestrel", "KestrelApplication"))
            .addMethod(createAppMethod)
            .addMethod(buildTestCreateAppMethod(kestrel, plan, testContributions))
            .addMethod(
                MethodSpec.methodBuilder("main")
                    .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
                    .addParameter(String[].class, "args")
                    .addStatement("new $T().createApp().start()", generatedType)
                    .build());
    if (plan.needsConfig() || !plan.orderedBeans().isEmpty()) {
      mainApplicationClass.addMethod(buildResolveOverrideHelper());
      mainApplicationClass.addMethod(buildHasOverrideHelper());
    }
    return mainApplicationClass.build();
  }

  @Override
  public boolean hasErrors() {
    return hasErrors;
  }

  private CodeBlock buildProdBody(
      ClassName kestrel, BeanWiringPlan plan, List<CodeBlock> contributions) {
    CodeBlock.Builder body = CodeBlock.builder().addStatement("var builder = $T.create()", kestrel);
    if (plan.needsConfig()) {
      CodeBlock cfgExpr =
          plan.configExpression() != null
              ? plan.configExpression()
              : CodeBlock.of("$T.load()", ConfigCodegen.CONFIG_CLASS);
      body.add("var $L = ", BeanWiringPlan.STARTUP_CONFIG_VAR).add(cfgExpr).add(";\n");
      body.addStatement("builder.config($L)", BeanWiringPlan.STARTUP_CONFIG_VAR);
    }
    for (WiredBean bean : plan.orderedBeans()) {
      for (CodeBlock prep : bean.paramPrepStatements()) {
        body.add(prep);
      }
      body.add("var $L = ", bean.varName()).add(bean.creationExpression()).add(";\n");
      if (bean.lifecycleKind() == LifecycleKind.LIFECYCLE_COMPONENT) {
        body.addStatement("builder.addComponent($L)", bean.varName());
      } else if (bean.lifecycleKind() == LifecycleKind.AUTO_CLOSEABLE) {
        body.addStatement(
            "builder.addComponent($T.fromCloseable($L))",
            ClassName.get("io.kestrel", "LifecycleComponent"),
            bean.varName());
      }
    }
    for (CodeBlock contribution : contributions) {
      body.add(contribution);
    }
    body.addStatement("return builder.build()");
    return body.build();
  }

  private MethodSpec buildTestCreateAppMethod(
      ClassName kestrel, BeanWiringPlan plan, List<CodeBlock> testContributions) {
    CodeBlock.Builder body = CodeBlock.builder().addStatement("var builder = $T.create()", kestrel);
    if (plan.needsConfig()) {
      CodeBlock cfgExpr =
          plan.configExpression() != null
              ? plan.configExpression()
              : CodeBlock.of("$T.load()", ConfigCodegen.CONFIG_CLASS);
      body.add(
          "var $L = resolveOverride($L, $T.class, () -> ",
          BeanWiringPlan.STARTUP_CONFIG_VAR,
          BeanWiringPlan.OVERRIDES_VAR,
          ConfigCodegen.CONFIG_CLASS);
      body.add(cfgExpr).add(", $T.class);\n", ConfigCodegen.CONFIG_CLASS);
      body.addStatement("builder.config($L)", BeanWiringPlan.STARTUP_CONFIG_VAR);
    }
    for (WiredBean bean : plan.orderedBeans()) {
      emitTestBean(body, bean);
    }
    for (CodeBlock contribution : testContributions) {
      body.add(contribution);
    }
    body.addStatement("return builder.build()");

    TypeName controllersType =
        ParameterizedTypeName.get(
            ClassName.get(Set.class),
            ParameterizedTypeName.get(
                ClassName.get(Class.class), WildcardTypeName.subtypeOf(Object.class)));
    TypeName overridesType =
        ParameterizedTypeName.get(
            ClassName.get(Map.class),
            ParameterizedTypeName.get(
                ClassName.get(Class.class), WildcardTypeName.subtypeOf(Object.class)),
            ClassName.get(Object.class));

    return MethodSpec.methodBuilder("createApp")
        .addAnnotation(Override.class)
        .addModifiers(Modifier.PUBLIC)
        .returns(kestrel)
        .addParameter(controllersType, BeanWiringPlan.CONTROLLERS_VAR)
        .addParameter(overridesType, BeanWiringPlan.OVERRIDES_VAR)
        .addCode(body.build())
        .build();
  }

  private static void emitTestBean(CodeBlock.Builder body, WiredBean bean) {
    body.add(
        "$T $L = resolveOverride($L, $T.class, () -> {\n",
        bean.declaredTestType(),
        bean.varName(),
        BeanWiringPlan.OVERRIDES_VAR,
        rawTypeName(bean.declaredTestType()));
    for (CodeBlock prep : bean.paramPrepStatements()) {
      body.add("  ").add(prep);
    }
    body.add("  return ").add(bean.creationExpression()).add(";\n");
    body.add("}");
    appendOverrideKeys(body, bean.overrideKeys());
    body.add(");\n");
    if (bean.lifecycleKind() != LifecycleKind.NONE) {
      body.add("if (!hasOverride($L", BeanWiringPlan.OVERRIDES_VAR);
      appendOverrideKeys(body, bean.overrideKeys());
      body.add(")) {\n");
      if (bean.lifecycleKind() == LifecycleKind.LIFECYCLE_COMPONENT) {
        body.addStatement(
            "  if ($L instanceof $T lc) builder.addComponent(lc)",
            bean.varName(),
            ClassName.get("io.kestrel", "LifecycleComponent"));
      } else {
        body.addStatement(
            "  if ($L instanceof $T ac) builder.addComponent($T.fromCloseable(ac))",
            bean.varName(),
            AutoCloseable.class,
            ClassName.get("io.kestrel", "LifecycleComponent"));
      }
      body.add("}\n");
    }
  }

  private static void appendOverrideKeys(CodeBlock.Builder body, List<TypeName> keys) {
    for (TypeName key : keys) {
      body.add(", $T.class", rawTypeName(key));
    }
  }

  private static TypeName rawTypeName(TypeName type) {
    return type instanceof ParameterizedTypeName ptn ? ptn.rawType() : type;
  }

  private static MethodSpec buildResolveOverrideHelper() {
    TypeVariableName typeVar = TypeVariableName.get("T");
    TypeName overridesType =
        ParameterizedTypeName.get(
            ClassName.get(Map.class),
            ParameterizedTypeName.get(
                ClassName.get(Class.class), WildcardTypeName.subtypeOf(Object.class)),
            ClassName.get(Object.class));
    TypeName expectedClass =
        ParameterizedTypeName.get(
            ClassName.get(Class.class), WildcardTypeName.subtypeOf(Object.class));
    TypeName supplierOfT = ParameterizedTypeName.get(ClassName.get(Supplier.class), typeVar);
    TypeName keyArray =
        ParameterizedTypeName.get(
            ClassName.get(Class.class), WildcardTypeName.subtypeOf(Object.class));

    return MethodSpec.methodBuilder("resolveOverride")
        .addAnnotation(
            AnnotationSpec.builder(SuppressWarnings.class)
                .addMember("value", "$S", "unchecked")
                .build())
        .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
        .addTypeVariable(typeVar)
        .returns(typeVar)
        .addParameter(overridesType, "overrides")
        .addParameter(expectedClass, "expectedType")
        .addParameter(supplierOfT, "fallback")
        .addParameter(com.palantir.javapoet.ArrayTypeName.of(keyArray), "keys")
        .varargs(true)
        .beginControlFlow("if (overrides != null && !overrides.isEmpty())")
        .beginControlFlow("for ($T key : keys)", keyArray)
        .addStatement("Object value = overrides.get(key)")
        .beginControlFlow("if (value != null)")
        .addStatement("return (T) expectedType.cast(value)")
        .endControlFlow()
        .endControlFlow()
        .endControlFlow()
        .addStatement("return fallback.get()")
        .build();
  }

  private static MethodSpec buildHasOverrideHelper() {
    TypeName overridesType =
        ParameterizedTypeName.get(
            ClassName.get(Map.class),
            ParameterizedTypeName.get(
                ClassName.get(Class.class), WildcardTypeName.subtypeOf(Object.class)),
            ClassName.get(Object.class));
    TypeName keyArray =
        ParameterizedTypeName.get(
            ClassName.get(Class.class), WildcardTypeName.subtypeOf(Object.class));

    return MethodSpec.methodBuilder("hasOverride")
        .addModifiers(Modifier.PRIVATE, Modifier.STATIC)
        .returns(TypeName.BOOLEAN)
        .addParameter(overridesType, "overrides")
        .addParameter(com.palantir.javapoet.ArrayTypeName.of(keyArray), "keys")
        .varargs(true)
        .beginControlFlow("if (overrides == null || overrides.isEmpty())")
        .addStatement("return false")
        .endControlFlow()
        .beginControlFlow("for ($T key : keys)", keyArray)
        .beginControlFlow("if (overrides.containsKey(key))")
        .addStatement("return true")
        .endControlFlow()
        .endControlFlow()
        .addStatement("return false")
        .build();
  }

  private void writeApplicationServiceFile(String implementationClass) throws IOException {
    var file =
        requireEnv()
            .getFiler()
            .createResource(
                StandardLocation.CLASS_OUTPUT,
                "",
                "META-INF/services/io.kestrel.KestrelApplication");
    try (Writer writer = file.openWriter()) {
      writer.write(implementationClass + "\n");
    }
  }

  /**
   * Returns the discovered Kestrel application element. * @return The TypeElement annotated
   * with @Kestrel, or null if none was found.
   */
  @org.jspecify.annotations.Nullable public TypeElement getKestrelAppElement() {
    return kestrelAppElement;
  }
}
