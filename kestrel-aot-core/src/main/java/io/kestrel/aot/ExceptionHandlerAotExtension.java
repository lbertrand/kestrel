package io.kestrel.aot;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeMap;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.StandardLocation;

import io.kestrel.aot.annotations.ExceptionHandler;
import io.kestrel.aot.annotations.Text;
import io.kestrel.aot.api.MediaGenerator;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;

/**
 * AOT extension that compiles {@link ExceptionHandler} methods into a zero-reflection {@code
 * ExceptionMapper} powered by a Java 25 pattern-matching {@code switch}.
 */
@AutoService(KestrelAotExtension.class)
public class ExceptionHandlerAotExtension implements KestrelAotExtension {

  private static final String GENERATED_PACKAGE = "io.kestrel.generated";
  private static final String GENERATED_CLASS = "KestrelGeneratedExceptionMapper";
  private static final String KESTREL_REQUEST = "io.kestrel.KestrelRequest";
  private static final String KESTREL_RESPONSE = "io.kestrel.KestrelResponse";

  private ProcessingEnvironment processingEnv;
  private Types typeUtils;
  private TypeMirror throwableType;
  private MediaProcessor mediaProcessor;
  private final List<HandlerMeta> handlers = new ArrayList<>();
  private final Set<String> seenExceptionTypes = new HashSet<>();
  private boolean hasErrors;
  private boolean generated;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
    this.typeUtils = processingEnv.getTypeUtils();
    this.throwableType =
        processingEnv.getElementUtils().getTypeElement("java.lang.Throwable").asType();
    List<MediaGenerator> generators = new ArrayList<>();
    for (MediaGenerator generator :
        ServiceLoader.load(MediaGenerator.class, getClass().getClassLoader())) {
      generator.init(processingEnv);
      generators.add(generator);
    }
    this.mediaProcessor = new MediaProcessor(processingEnv, generators);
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
    if (!validateModifiers(method, owner)) {
      hasErrors = true;
      return;
    }
    HandlerMeta meta = parseAndValidateSignature(method, owner);
    if (meta == null) {
      hasErrors = true;
      return;
    }
    String exTypeKey = meta.exceptionType().toString();
    if (!seenExceptionTypes.add(exTypeKey)) {
      reportError("Duplicate @ExceptionHandler for exception type: " + exTypeKey, method);
      hasErrors = true;
      return;
    }
    handlers.add(meta);
  }

  private boolean validateModifiers(ExecutableElement method, TypeElement owner) {
    if (!owner.getModifiers().contains(Modifier.PUBLIC)
        || owner.getModifiers().contains(Modifier.ABSTRACT)) {
      reportError(
          "@ExceptionHandler enclosing class must be public and concrete: "
              + owner.getQualifiedName(),
          owner);
      return false;
    }
    if (owner.getNestingKind().isNested() && !owner.getModifiers().contains(Modifier.STATIC)) {
      reportError(
          "@ExceptionHandler nested class must be static: " + owner.getQualifiedName(), owner);
      return false;
    }
    if (!method.getModifiers().contains(Modifier.PUBLIC)) {
      reportError("@ExceptionHandler method must be public: " + method.getSimpleName(), method);
      return false;
    }
    return true;
  }

  private HandlerMeta parseAndValidateSignature(ExecutableElement method, TypeElement owner) {
    TypeMirror exType = null;
    boolean hasResponse = false;
    List<String> argNames = new ArrayList<>();

    for (VariableElement param : method.getParameters()) {
      TypeMirror paramType = param.asType();
      if (typeUtils.isAssignable(paramType, throwableType)) {
        if (exType != null) {
          reportError("@ExceptionHandler method must declare only one Throwable parameter", method);
          return null;
        }
        exType = paramType;
        argNames.add("ex");
      } else if (KESTREL_REQUEST.equals(paramType.toString())) {
        argNames.add("req");
      } else if (KESTREL_RESPONSE.equals(paramType.toString())) {
        hasResponse = true;
        argNames.add("res");
      } else {
        reportError("Unsupported parameter type in @ExceptionHandler method: " + paramType, param);
        return null;
      }
    }

    if (exType == null) {
      reportError("@ExceptionHandler method must declare a Throwable parameter", method);
      return null;
    }
    if (method.getReturnType().getKind() != TypeKind.VOID && hasResponse) {
      reportError(
          "@ExceptionHandler method with a KestrelResponse parameter must return void", method);
      return null;
    }

    int status = method.getAnnotation(ExceptionHandler.class).status();
    return new HandlerMeta(
        owner, method, exType, exceptionDepth(exType), status, hasResponse, List.copyOf(argNames));
  }

  private int exceptionDepth(TypeMirror type) {
    int depth = 0;
    Element el = typeUtils.asElement(type);
    while (el instanceof TypeElement te
        && !"java.lang.Object".equals(te.getQualifiedName().toString())) {
      depth++;
      TypeMirror superType = te.getSuperclass();
      el = superType.getKind() == TypeKind.DECLARED ? typeUtils.asElement(superType) : null;
    }
    return depth;
  }

  @Override
  public void generate() throws IOException {
    if (handlers.isEmpty() || hasErrors) {
      return;
    }

    TypeSpec.Builder typeBuilder =
        TypeSpec.classBuilder(GENERATED_CLASS)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(ClassName.get("io.kestrel", "ExceptionMapper"));

    MediaContext mediaContext = new MediaContext();
    Map<TypeElement, List<ExecutableElement>> byOwner = groupMethodsByOwner();
    Map<String, String> ownerFields =
        addOwnerFieldsAndCollectMedia(typeBuilder, mediaContext, byOwner);

    List<HandlerMeta> sortedHandlers =
        handlers.stream()
            .sorted(
                Comparator.comparingInt(HandlerMeta::depth)
                    .reversed()
                    .thenComparing(m -> m.exceptionType().toString()))
            .toList();

    typeBuilder.addMethod(buildHandleMethod(sortedHandlers, ownerFields, mediaContext));

    JavaFile.builder(GENERATED_PACKAGE, typeBuilder.build())
        .build()
        .writeTo(processingEnv.getFiler());
    writeServiceFile();
    generated = true;
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar) {
    if (!generated) {
      return List.of();
    }
    ClassName mapperClass = ClassName.get(GENERATED_PACKAGE, GENERATED_CLASS);
    return List.of(CodeBlock.of("$L.exceptionMapper(new $T());\n", builderVar, mapperClass));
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

    Map<String, String> ownerFields = new LinkedHashMap<>();
    int index = 0;
    for (var entry : sortedOwners.entrySet()) {
      TypeElement owner = entry.getValue();
      mediaProcessor.collectReturnMediaTypes(typeBuilder, mediaContext, owner, byOwner.get(owner));

      String fieldName = "handler" + index++;
      ownerFields.put(entry.getKey(), fieldName);
      TypeName ownerType = TypeName.get(owner.asType());
      typeBuilder.addField(
          FieldSpec.builder(ownerType, fieldName, Modifier.PRIVATE, Modifier.FINAL)
              .initializer("new $T()", ownerType)
              .build());
    }
    return ownerFields;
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

    method.beginControlFlow("if (throwable == null)");
    method.addStatement("return false");
    method.endControlFlow();

    method.beginControlFlow("switch (throwable)");
    boolean catchAll = false;
    for (HandlerMeta meta : sortedHandlers) {
      if ("java.lang.Throwable".equals(meta.exceptionType().toString())) {
        catchAll = true;
      }
      String ownerField = ownerFields.get(meta.owner().getQualifiedName().toString());
      method.addCode("case $T ex -> {\n$>", TypeName.get(meta.exceptionType()));
      method.addCode(buildCaseBody(meta, ownerField, mediaContext));
      method.addCode("return true;\n$<}\n");
    }
    if (!catchAll) {
      method.addCode("default -> {\n$>return false;\n$<}\n");
    }
    method.endControlFlow();
    return method.build();
  }

  private CodeBlock buildCaseBody(HandlerMeta meta, String ownerField, MediaContext mediaContext) {
    CodeBlock call =
        CodeBlock.of(
            "$L.$L($L)",
            ownerField,
            meta.method().getSimpleName(),
            String.join(", ", meta.argNames()));

    CodeBlock.Builder body = CodeBlock.builder();
    TypeMirror returnType = meta.method().getReturnType();
    if (MediaProcessor.isResponseType(returnType)) {
      MediaProcessor.generateResponseWrite(body, call, returnType, mediaContext);
      return body.build();
    }
    if (returnType.getKind() == TypeKind.VOID) {
      body.addStatement("$L", call);
      if (!meta.hasResponseParam()) {
        if (meta.status() == 204) {
          body.addStatement("res.noContent()");
        } else {
          body.addStatement("res.status($L)", meta.status());
          body.addStatement("res.send($S)", "");
        }
      }
      return body.build();
    }

    String typeKey = returnType.toString();
    MediaGenerator gen = mediaContext.typeToGenerator.get(typeKey);
    String fieldName = mediaContext.typeToField.get(typeKey);
    if (gen != null) {
      body.addStatement("res.status($L)", meta.status());
      body.add(gen.generateWrite(fieldName, "res", call));
    }
    return body.build();
  }

  private void writeServiceFile() throws IOException {
    var file =
        processingEnv
            .getFiler()
            .createResource(
                StandardLocation.CLASS_OUTPUT, "", "META-INF/services/io.kestrel.ExceptionMapper");
    try (Writer writer = file.openWriter()) {
      writer.write(GENERATED_PACKAGE + "." + GENERATED_CLASS + "\n");
    }
  }

  private void reportError(String message, Element element) {
    processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
  }

  private record HandlerMeta(
      TypeElement owner,
      ExecutableElement method,
      TypeMirror exceptionType,
      int depth,
      int status,
      boolean hasResponseParam,
      List<String> argNames) {}
}
