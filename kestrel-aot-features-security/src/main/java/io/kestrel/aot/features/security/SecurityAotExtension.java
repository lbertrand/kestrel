package io.kestrel.aot.features.security;

import java.io.IOException;
import java.lang.annotation.Annotation;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Kestrel;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.security.Authenticated;
import io.kestrel.aot.security.Authorize;
import io.kestrel.aot.security.RequiresPermission;
import io.kestrel.aot.security.RolesAllowed;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.AnnotationSpec;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/**
 * Compile-time {@link KestrelAotExtension} generating {@code KestrelSecurityFilter} and registering
 * {@code Security.exceptionMapper()} when security annotations are active in a {@code @Kestrel}
 * application.
 */
@AutoService(KestrelAotExtension.class)
public class SecurityAotExtension implements KestrelAotExtension {

  private static final String GENERATED_PACKAGE = "io.kestrel.generated";
  private static final String GENERATED_FILTER = "KestrelSecurityFilter";
  private static final ClassName FILTER_ANN = ClassName.get("io.kestrel.aot.annotations", "Filter");
  private static final ClassName INJECT_ANN = ClassName.get("io.kestrel.aot.annotations", "Inject");
  private static final ClassName KESTREL_FILTER = ClassName.get("io.kestrel", "KestrelFilter");
  private static final ClassName KESTREL_REQ = ClassName.get("io.kestrel", "KestrelRequest");
  private static final ClassName KESTREL_RES = ClassName.get("io.kestrel", "KestrelResponse");
  private static final ClassName FILTER_CHAIN = ClassName.get("io.kestrel", "FilterChain");
  private static final ClassName AUTHENTICATOR =
      ClassName.get("io.kestrel.security", "Authenticator");
  private static final ClassName SECURITY = ClassName.get("io.kestrel.security", "Security");

  private static final List<Class<? extends Annotation>> SECURITY_ANNOTATIONS =
      List.of(Authenticated.class, RolesAllowed.class, RequiresPermission.class, Authorize.class);
  private static final List<Class<? extends Annotation>> ROUTE_VERBS =
      List.of(Get.class, Post.class, Put.class, Delete.class, Patch.class);

  private @Nullable ProcessingEnvironment processingEnv;
  private final Set<String> validatedElements = new HashSet<>();
  private boolean hasKestrelApp;
  private boolean securityActive;
  private boolean filterGenerated;

  private ProcessingEnvironment requireEnv() {
    return Objects.requireNonNull(processingEnv, "ProcessingEnvironment not initialized");
  }

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        Authenticated.class.getName(),
        RolesAllowed.class.getName(),
        RequiresPermission.class.getName(),
        Authorize.class.getName(),
        Kestrel.class.getName());
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element el : roundEnv.getElementsAnnotatedWith(Kestrel.class)) {
      if (el.getKind() == ElementKind.CLASS) {
        hasKestrelApp = true;
      }
    }
    if (!securityActive) {
      securityActive =
          !roundEnv.getElementsAnnotatedWith(Authenticated.class).isEmpty()
              || !roundEnv.getElementsAnnotatedWith(RolesAllowed.class).isEmpty()
              || !roundEnv.getElementsAnnotatedWith(RequiresPermission.class).isEmpty()
              || !roundEnv.getElementsAnnotatedWith(Authorize.class).isEmpty();
    }
    validateSecurityTargets(roundEnv);
  }

  private void validateSecurityTargets(RoundEnvironment roundEnv) {
    for (Class<? extends Annotation> ann : SECURITY_ANNOTATIONS) {
      for (Element el : roundEnv.getElementsAnnotatedWith(ann)) {
        if (validatedElements.add(elementKey(el))) {
          validateSecurityElement(el);
        }
      }
    }
  }

  private void validateSecurityElement(Element el) {
    if (el instanceof ExecutableElement method) {
      if (!isControllerClass(method.getEnclosingElement()) || !hasRouteVerb(method)) {
        error(
            method,
            "Security annotation on '"
                + method.getSimpleName()
                + "' is only enforced on controller route handler methods"
                + " (@Get/@Post/@Put/@Delete/@Patch)");
        return;
      }
      if (method.getModifiers().contains(Modifier.PRIVATE)
          || method.getModifiers().contains(Modifier.STATIC)) {
        error(
            method,
            "Security annotation on '"
                + method.getSimpleName()
                + "' cannot be applied to private or static methods");
      }
    } else if (el instanceof TypeElement type) {
      boolean hasRoutes = type.getAnnotation(Path.class) != null || hasAnyRouteMethod(type);
      if (type.getKind() != ElementKind.CLASS || !hasRoutes) {
        error(
            type,
            "Class-level security annotation on '"
                + type.getSimpleName()
                + "' is only enforced on route controllers (@Path or classes declaring HTTP route"
                + " methods)");
      }
    }
  }

  private static boolean isControllerClass(@Nullable Element enclosing) {
    return enclosing instanceof TypeElement te && te.getKind() == ElementKind.CLASS;
  }

  private static boolean hasRouteVerb(ExecutableElement method) {
    for (Class<? extends Annotation> verb : ROUTE_VERBS) {
      if (method.getAnnotation(verb) != null) {
        return true;
      }
    }
    return false;
  }

  private static boolean hasAnyRouteMethod(TypeElement type) {
    for (Element enclosed : type.getEnclosedElements()) {
      if (enclosed instanceof ExecutableElement exec && hasRouteVerb(exec)) {
        return true;
      }
    }
    return false;
  }

  private static String elementKey(Element el) {
    if (el instanceof TypeElement te) {
      return "T:" + te.getQualifiedName();
    }
    Element enclosing = el.getEnclosingElement();
    String owner = enclosing instanceof TypeElement te ? te.getQualifiedName().toString() : "";
    return "M:" + owner + "#" + el;
  }

  private void error(Element element, String message) {
    requireEnv().getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  @Override
  public void generateInitial() throws IOException {
    if (!hasKestrelApp || !securityActive || filterGenerated) {
      return;
    }
    filterGenerated = true;
    generateSecurityFilter().writeTo(Objects.requireNonNull(processingEnv).getFiler());
  }

  @Override
  public void generate() {}

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    if (!hasKestrelApp || !securityActive) {
      return List.of();
    }
    return List.of(
        CodeBlock.of("$L.exceptionMapper($T.exceptionMapper());\n", builderVar, SECURITY));
  }

  private JavaFile generateSecurityFilter() {
    AnnotationSpec filterAnnotation =
        AnnotationSpec.builder(FILTER_ANN).addMember("order", "$L", -1000).build();

    MethodSpec ctor =
        MethodSpec.constructorBuilder()
            .addAnnotation(INJECT_ANN)
            .addModifiers(Modifier.PUBLIC)
            .addParameter(AUTHENTICATOR, "authenticator")
            .addStatement("this.delegate = $T.filter(authenticator)", SECURITY)
            .build();

    MethodSpec filterMethod =
        MethodSpec.methodBuilder("filter")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addParameter(KESTREL_REQ, "request")
            .addParameter(KESTREL_RES, "response")
            .addParameter(FILTER_CHAIN, "chain")
            .addStatement("this.delegate.filter(request, response, chain)")
            .build();

    TypeSpec type =
        TypeSpec.classBuilder(GENERATED_FILTER)
            .addAnnotation(filterAnnotation)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(KESTREL_FILTER)
            .addField(KESTREL_FILTER, "delegate", Modifier.PRIVATE, Modifier.FINAL)
            .addMethod(ctor)
            .addMethod(filterMethod)
            .build();

    return JavaFile.builder(GENERATED_PACKAGE, type).build();
  }
}
