package io.kestrel.aot;

import java.io.IOException;
import java.util.Collections;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Kestrel;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;

/**
 * The core AOT extension for Kestrel applications. *
 *
 * <p>This extension is responsible for processing the {@link Kestrel} annotation and generating the
 * main application bootstrap class. It orchestrates the discovery of {@code RouteProvider}
 * implementations at runtime using the {@code ServiceLoader} pattern.
 */
@AutoService(KestrelAotExtension.class)
public class CoreAotExtension implements KestrelAotExtension {

  private ProcessingEnvironment processingEnv;
  private TypeElement kestrelAppElement;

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
   * Generates the AOT bootstrap class for the Kestrel application. *
   *
   * <p>The generated class includes a {@code main} method that initializes the Kestrel runtime,
   * loads all registered {@code RouteProvider} instances, and starts the server.
   */
  @Override
  public void generate() throws IOException {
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

    // Decoupled ClassNames to ensure generation works even if types aren't on processor path
    var kestrel = ClassName.get("io.kestrel", "Kestrel");
    var routeProvider = ClassName.get("io.kestrel", "RouteProvider");
    var exceptionMapper = ClassName.get("io.kestrel", "ExceptionMapper");
    var serviceLoader = ClassName.get("java.util", "ServiceLoader");

    var mainMethod =
        MethodSpec.methodBuilder("main")
            .addModifiers(Modifier.PUBLIC, Modifier.STATIC)
            .addParameter(String[].class, "args")
            .addStatement("var builder = $T.create()", kestrel)
            .beginControlFlow(
                "for (var provider : $T.load($T.class))", serviceLoader, routeProvider)
            .addStatement("builder.routes(provider)")
            .endControlFlow()
            .beginControlFlow(
                "for (var mapper : $T.load($T.class))", serviceLoader, exceptionMapper)
            .addStatement("builder.exceptionMapper(mapper)")
            .endControlFlow()
            .addStatement("builder.build().start()")
            .build();

    var mainApplicationClass =
        TypeSpec.classBuilder(generatedClassName)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addMethod(mainMethod)
            .build();

    JavaFile.builder(packageName, mainApplicationClass).build().writeTo(processingEnv.getFiler());

    processingEnv
        .getMessager()
        .printMessage(
            Diagnostic.Kind.NOTE,
            "CoreAotExtension: Generated bootstrap class: "
                + packageName
                + "."
                + generatedClassName);
  }

  /**
   * Returns the discovered Kestrel application element. * @return The TypeElement annotated
   * with @Kestrel, or null if none was found.
   */
  public TypeElement getKestrelAppElement() {
    return kestrelAppElement;
  }
}
