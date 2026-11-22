package io.kestrel.aot;

import java.io.IOException;
import java.io.Writer;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;
import javax.tools.StandardLocation;

import io.kestrel.aot.annotations.Kestrel;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;

/**
 * The core AOT extension for Kestrel applications.
 *
 * <p>This extension processes the {@link Kestrel} annotation and generates the main application
 * bootstrap class implementing {@code KestrelApplication} with direct programmatic wiring.
 */
@AutoService(KestrelAotExtension.class)
public class CoreAotExtension implements KestrelAotExtension {

  private ProcessingEnvironment processingEnv;
  private TypeElement kestrelAppElement;
  private boolean hasErrors;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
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
          processingEnv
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
        processingEnv
            .getMessager()
            .printMessage(
                Diagnostic.Kind.NOTE,
                "CoreAotExtension: Found Kestrel app class: " + kestrelAppClass.getQualifiedName());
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
    generateApplication(List.of());
  }

  void generateApplication(List<CodeBlock> contributions) throws IOException {
    if (hasErrors) {
      return;
    }
    if (kestrelAppElement == null) {
      processingEnv
          .getMessager()
          .printMessage(
              Diagnostic.Kind.NOTE,
              "No @Kestrel application found, skipping main application generation.");
      return;
    }

    var packageName =
        processingEnv
            .getElementUtils()
            .getPackageOf(kestrelAppElement)
            .getQualifiedName()
            .toString();
    var appClassName = kestrelAppElement.getSimpleName().toString();
    var generatedClassName = appClassName + "_AotApplication";

    var kestrel = ClassName.get("io.kestrel", "Kestrel");
    var kestrelApplication = ClassName.get("io.kestrel", "KestrelApplication");
    var generatedType = ClassName.get(packageName, generatedClassName);

    var createAppBody = CodeBlock.builder().addStatement("var builder = $T.create()", kestrel);
    for (CodeBlock contribution : contributions) {
      createAppBody.add(contribution);
    }
    createAppBody.addStatement("return builder.build()");

    var createAppMethod =
        MethodSpec.methodBuilder("createApp")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(kestrel)
            .addCode(createAppBody.build())
            .build();

    var mainMethod =
        MethodSpec.methodBuilder("main")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addParameter(String[].class, "args")
            .addStatement("new $T().createApp().start()", generatedType)
            .build();

    var mainApplicationClass =
        TypeSpec.classBuilder(generatedClassName)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(kestrelApplication)
            .addMethod(createAppMethod)
            .addMethod(mainMethod)
            .build();

    JavaFile.builder(packageName, mainApplicationClass).build().writeTo(processingEnv.getFiler());
    writeApplicationServiceFile(packageName + "." + generatedClassName);

    processingEnv
        .getMessager()
        .printMessage(
            Diagnostic.Kind.NOTE,
            "CoreAotExtension: Generated bootstrap class: "
                + packageName
                + "."
                + generatedClassName);
  }

  private void writeApplicationServiceFile(String implementationClass) throws IOException {
    var file =
        processingEnv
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
  public TypeElement getKestrelAppElement() {
    return kestrelAppElement;
  }
}
