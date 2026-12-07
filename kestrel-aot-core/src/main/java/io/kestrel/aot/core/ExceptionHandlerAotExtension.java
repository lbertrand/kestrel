package io.kestrel.aot.core;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import javax.tools.StandardLocation;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.ExceptionHandler;
import io.kestrel.aot.annotations.Text;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.api.MediaGenerator;
import io.kestrel.aot.core.ExceptionHandlerCodegen.HandlerMeta;
import io.kestrel.aot.support.ElementSupport;
import io.kestrel.aot.support.MediaSupport;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;

/**
 * AOT extension that compiles global {@link ExceptionHandler} methods into a zero-reflection {@code
 * ExceptionMapper} powered by a Java 25 pattern-matching {@code switch}.
 */
@AutoService(KestrelAotExtension.class)
public class ExceptionHandlerAotExtension implements KestrelAotExtension {

  private static final String GENERATED_PACKAGE = "io.kestrel.generated";
  private static final String GENERATED_CLASS = "KestrelGeneratedExceptionMapper";

  private @org.jspecify.annotations.Nullable ProcessingEnvironment processingEnv;
  private @org.jspecify.annotations.Nullable Types typeUtils;
  private @org.jspecify.annotations.Nullable TypeMirror throwableType;
  private @org.jspecify.annotations.Nullable MediaProcessor mediaProcessor;
  private final List<HandlerMeta> handlers = new ArrayList<>();
  private final Set<String> seenExceptionTypes = new HashSet<>();
  private boolean hasErrors;
  private boolean generated;
  private final List<TypeElement> orderedOwners = new ArrayList<>();
  private boolean ownersHaveNoArgCtors = true;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
    this.typeUtils = processingEnv.getTypeUtils();
    this.throwableType =
        processingEnv.getElementUtils().getTypeElement("java.lang.Throwable").asType();
    List<MediaGenerator> generators = MediaSupport.loadMediaGenerators(processingEnv);
    this.mediaProcessor = new MediaProcessor(processingEnv, generators);
  }

  @Override
  public boolean hasErrors() {
    return hasErrors;
  }

  private MediaProcessor requireMediaProcessor() {
    return java.util.Objects.requireNonNull(mediaProcessor);
  }

  private TypeMirror requireThrowableType() {
    return java.util.Objects.requireNonNull(throwableType);
  }

  private Types requireTypeUtils() {
    return java.util.Objects.requireNonNull(typeUtils);
  }

  private ProcessingEnvironment requireEnv() {
    return java.util.Objects.requireNonNull(processingEnv);
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(ExceptionHandler.class.getName(), Text.class.getName(), "io.kestrel.json.Json");
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    for (Element element : roundEnv.getElementsAnnotatedWith(ExceptionHandler.class)) {
      if (element instanceof ExecutableElement method) {
        analyzeHandlerMethod(method);
      }
    }
  }

  private void analyzeHandlerMethod(ExecutableElement method) {
    if (!(method.getEnclosingElement() instanceof TypeElement owner)) {
      return;
    }
    if (ExceptionHandlerCodegen.isControllerClass(owner)) {
      return;
    }
    if (!ExceptionHandlerCodegen.validateModifiers(method, owner, requireEnv())) {
      hasErrors = true;
      return;
    }
    Optional<HandlerMeta> metaOpt =
        ExceptionHandlerCodegen.parseAndValidateSignature(
            method, owner, requireEnv(), requireTypeUtils(), requireThrowableType());
    if (metaOpt.isEmpty()) {
      hasErrors = true;
      return;
    }
    HandlerMeta meta = metaOpt.get();
    String exTypeKey = meta.exceptionType().toString();
    if (!seenExceptionTypes.add(exTypeKey)) {
      ExceptionHandlerCodegen.reportError(
          requireEnv(), "Duplicate @ExceptionHandler for exception type: " + exTypeKey, method);
      hasErrors = true;
      return;
    }
    handlers.add(meta);
  }

  @Override
  public void generate() throws IOException {
    if (handlers.isEmpty() || hasErrors) {
      return;
    }

    TypeSpec.Builder typeBuilder =
        TypeSpec.classBuilder(GENERATED_CLASS)
            .addAnnotation(ElementSupport.generatedAnnotation())
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(ClassName.get("io.kestrel", "ExceptionMapper"));

    MediaContext mediaContext = new MediaContext();
    Map<TypeElement, List<ExecutableElement>> byOwner = groupMethodsByOwner();
    Map<String, String> ownerFields =
        addOwnerFieldsAndCollectMedia(typeBuilder, mediaContext, byOwner);

    List<HandlerMeta> sortedHandlers = ExceptionHandlerCodegen.sortBySpecificity(handlers);
    typeBuilder.addMethod(buildHandleMethod(sortedHandlers, ownerFields, mediaContext));

    JavaFile.builder(GENERATED_PACKAGE, typeBuilder.build())
        .build()
        .writeTo(requireEnv().getFiler());
    if (ownersHaveNoArgCtors) {
      writeServiceFile();
    }
    generated = true;
  }

  @Override
  public Set<TypeElement> requiredBeans() {
    return hasErrors || handlers.isEmpty() ? Set.of() : new LinkedHashSet<>(orderedOwners);
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar) {
    return contributeToApplication(builderVar, null);
  }

  @Override
  public List<CodeBlock> contributeToApplication(
      String builderVar, @org.jspecify.annotations.Nullable BeanWiringContext wiring) {
    if (!generated) {
      return List.of();
    }
    ClassName mapperClass = ClassName.get(GENERATED_PACKAGE, GENERATED_CLASS);
    if (wiring == null || orderedOwners.isEmpty()) {
      return List.of(CodeBlock.of("$L.exceptionMapper(new $T());\n", builderVar, mapperClass));
    }
    CodeBlock.Builder call =
        CodeBlock.builder().add("$L.exceptionMapper(new $T(", builderVar, mapperClass);
    for (int i = 0; i < orderedOwners.size(); i++) {
      if (i > 0) {
        call.add(", ");
      }
      call.add(wiring.resolve(orderedOwners.get(i)));
    }
    call.add("));\n");
    return List.of(call.build());
  }

  private Map<TypeElement, List<ExecutableElement>> groupMethodsByOwner() {
    Map<TypeElement, List<ExecutableElement>> byOwner = new LinkedHashMap<>();
    for (HandlerMeta meta : handlers) {
      byOwner.computeIfAbsent(meta.owner(), k -> new ArrayList<>()).add(meta.method());
    }
    return byOwner;
  }

  private Map<String, String> addOwnerFieldsAndCollectMedia(
      TypeSpec.Builder typeBuilder,
      MediaContext mediaContext,
      Map<TypeElement, List<ExecutableElement>> byOwner) {
    Map<String, TypeElement> sortedOwners = new TreeMap<>();
    for (TypeElement owner : byOwner.keySet()) {
      sortedOwners.put(owner.getQualifiedName().toString(), owner);
    }

    orderedOwners.clear();
    ownersHaveNoArgCtors = true;
    Map<String, String> ownerFields = new LinkedHashMap<>();
    MethodSpec.Builder injectedCtor = MethodSpec.constructorBuilder().addModifiers(Modifier.PUBLIC);
    MethodSpec.Builder noArgCtor = MethodSpec.constructorBuilder().addModifiers(Modifier.PUBLIC);
    int index = 0;
    for (var entry : sortedOwners.entrySet()) {
      TypeElement owner = entry.getValue();
      orderedOwners.add(owner);
      requireMediaProcessor()
          .collectReturnMediaTypes(
              typeBuilder,
              mediaContext,
              owner,
              java.util.Objects.requireNonNull(byOwner.get(owner)));

      String fieldName = "handler" + index++;
      ownerFields.put(entry.getKey(), fieldName);
      TypeName ownerType = TypeName.get(owner.asType());
      typeBuilder.addField(
          FieldSpec.builder(ownerType, fieldName, Modifier.PRIVATE, Modifier.FINAL).build());
      injectedCtor.addParameter(ownerType, fieldName);
      injectedCtor.addStatement("this.$L = $L", fieldName, fieldName);
      noArgCtor.addStatement("this.$L = new $T()", fieldName, ownerType);
      if (!hasAccessibleNoArgCtor(owner)) {
        ownersHaveNoArgCtors = false;
      }
    }
    if (ownersHaveNoArgCtors && !orderedOwners.isEmpty()) {
      typeBuilder.addMethod(noArgCtor.build());
    }
    if (!orderedOwners.isEmpty()) {
      typeBuilder.addMethod(injectedCtor.build());
    }
    return ownerFields;
  }

  private static boolean hasAccessibleNoArgCtor(TypeElement owner) {
    return owner.getEnclosedElements().stream()
        .filter(e -> e.getKind() == javax.lang.model.element.ElementKind.CONSTRUCTOR)
        .map(ExecutableElement.class::cast)
        .anyMatch(c -> c.getParameters().isEmpty() && !c.getModifiers().contains(Modifier.PRIVATE));
  }

  private MethodSpec buildHandleMethod(
      List<HandlerMeta> sortedHandlers,
      Map<String, String> ownerFields,
      MediaContext mediaContext) {
    MethodSpec.Builder method =
        MethodSpec.methodBuilder("handle")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .returns(TypeName.BOOLEAN)
            .addParameter(Throwable.class, "throwable")
            .addParameter(ClassName.get("io.kestrel", "KestrelRequest"), "req")
            .addParameter(ClassName.get("io.kestrel", "KestrelResponse"), "res");
    ExceptionHandlerCodegen.appendSwitchDispatch(
        method,
        sortedHandlers,
        meta ->
            java.util.Objects.requireNonNull(
                ownerFields.get(meta.owner().getQualifiedName().toString())),
        mediaContext);
    return method.build();
  }

  private void writeServiceFile() throws IOException {
    var file =
        requireEnv()
            .getFiler()
            .createResource(
                StandardLocation.CLASS_OUTPUT, "", "META-INF/services/io.kestrel.ExceptionMapper");
    try (Writer writer = file.openWriter()) {
      writer.write(GENERATED_PACKAGE + "." + GENERATED_CLASS + "\n");
    }
  }
}
