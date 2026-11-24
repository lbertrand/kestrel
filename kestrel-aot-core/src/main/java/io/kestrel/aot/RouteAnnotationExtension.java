package io.kestrel.aot;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.ConfigPrefix;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.ExceptionHandler;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Inject;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.aot.annotations.QueryParam;
import io.kestrel.aot.annotations.Text;
import io.kestrel.aot.annotations.Value;
import io.kestrel.aot.api.BeanWiringContext;
import io.kestrel.aot.api.MediaGenerator;
import io.kestrel.aot.api.ParameterValidatorGenerator;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.ParameterizedTypeName;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;

@AutoService(KestrelAotExtension.class)
@org.jspecify.annotations.NullUnmarked
public class RouteAnnotationExtension implements KestrelAotExtension {

  private ProcessingEnvironment processingEnv;
  private final Map<TypeElement, List<ExecutableElement>> routesToProcess = new HashMap<>();
  private final List<ProviderEntry> generatedProviderEntries = new ArrayList<>();
  private List<MediaGenerator> mediaGenerators;
  private MediaProcessor mediaProcessor;
  private List<ParameterValidatorGenerator> paramValidators;

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
    this.mediaGenerators = new ArrayList<>();
    ServiceLoader<MediaGenerator> loader =
        ServiceLoader.load(MediaGenerator.class, getClass().getClassLoader());
    for (MediaGenerator generator : loader) {
      generator.init(processingEnv);
      mediaGenerators.add(generator);
    }
    this.mediaProcessor = new MediaProcessor(processingEnv, mediaGenerators);
    this.paramValidators = new ArrayList<>();
    for (ParameterValidatorGenerator validator :
        ServiceLoader.load(ParameterValidatorGenerator.class, getClass().getClassLoader())) {
      validator.init(processingEnv);
      paramValidators.add(validator);
    }
  }

  @Override
  public Set<String> getSupportedAnnotationTypes() {
    return Set.of(
        Get.class.getName(),
        Post.class.getName(),
        Put.class.getName(),
        Delete.class.getName(),
        Patch.class.getName(),
        Path.class.getName(),
        PathParam.class.getName(),
        QueryParam.class.getName(),
        Body.class.getName(),
        Value.class.getName(),
        ConfigPrefix.class.getName(),
        ExceptionHandler.class.getName(),
        Inject.class.getName(),
        Text.class.getName(),
        "io.kestrel.json.Json");
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    List<Class<? extends java.lang.annotation.Annotation>> verbs =
        List.of(Get.class, Post.class, Put.class, Delete.class, Patch.class);

    for (var verb : verbs) {
      for (Element element : roundEnv.getElementsAnnotatedWith(verb)) {
        if (element instanceof ExecutableElement method) {
          TypeElement controller = (TypeElement) method.getEnclosingElement();
          routesToProcess.computeIfAbsent(controller, k -> new ArrayList<>()).add(method);
        }
      }
    }
  }

  @Override
  public void generate() throws IOException {
    if (routesToProcess.isEmpty()) {
      return;
    }

    List<Map.Entry<TypeElement, List<ExecutableElement>>> sortedEntries =
        routesToProcess.entrySet().stream()
            .sorted(Comparator.comparing(e -> e.getKey().getQualifiedName().toString()))
            .toList();

    List<String> serviceProviders = new ArrayList<>();
    for (var entry : sortedEntries) {
      TypeElement controller = entry.getKey();
      String pkg =
          processingEnv.getElementUtils().getPackageOf(controller).getQualifiedName().toString();
      String cls = controller.getSimpleName() + "_RouteProvider";

      Boolean hasBeanDeps = writeRouteProvider(controller, entry.getValue(), pkg, cls);
      if (hasBeanDeps != null) {
        generatedProviderEntries.add(new ProviderEntry(controller, ClassName.get(pkg, cls)));
        if (!hasBeanDeps) {
          serviceProviders.add(pkg + "." + cls);
        }
      }
    }
    if (!serviceProviders.isEmpty()) {
      RouteProviderHeaderCodegen.writeServiceFile(processingEnv, serviceProviders);
    }
  }

  @Override
  public Set<TypeElement> requiredBeans() {
    Set<TypeElement> controllers = new LinkedHashSet<>();
    for (ProviderEntry entry : generatedProviderEntries) {
      controllers.add(entry.controller());
    }
    return controllers;
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar) {
    return contributeToApplication(builderVar, null);
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar, BeanWiringContext wiring) {
    List<CodeBlock> contributions = new ArrayList<>();
    for (ProviderEntry entry : generatedProviderEntries) {
      CodeBlock stmt =
          wiring == null
              ? CodeBlock.of("$L.routes(new $T());\n", builderVar, entry.providerClass())
              : CodeBlock.of(
                  "$L.routes(new $T($L));\n",
                  builderVar,
                  entry.providerClass(),
                  wiring.resolve(entry.controller()));
      if (wiring != null && wiring.isTestMode() && wiring.controllersFilterVar() != null) {
        String filterVar = wiring.controllersFilterVar();
        contributions.add(
            CodeBlock.builder()
                .beginControlFlow(
                    "if ($L == null || $L.isEmpty() || $L.contains($T.class))",
                    filterVar,
                    filterVar,
                    filterVar,
                    ClassName.get(entry.controller()))
                .add(stmt)
                .endControlFlow()
                .build());
      } else {
        contributions.add(stmt);
      }
    }
    return contributions;
  }

  private Boolean writeRouteProvider(
      TypeElement controller, List<ExecutableElement> methods, String pkg, String cls)
      throws IOException {
    Optional<List<? extends VariableElement>> ctorParamsOpt =
        ConfigCodegen.resolveControllerConstructor(controller, processingEnv);
    if (ctorParamsOpt.isEmpty()) {
      return null;
    }
    List<? extends VariableElement> ctorParams = ctorParamsOpt.get();
    boolean hasBeanDeps = ctorParams.stream().anyMatch(p -> !ConfigCodegen.isBuiltInConfigParam(p));

    ClassName routerClass = ClassName.get("io.kestrel", "Router");
    TypeSpec.Builder typeBuilder =
        TypeSpec.classBuilder(cls)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(ClassName.get("io.kestrel", "RouteProvider"));
    RouteProviderHeaderCodegen.addConstructors(
        typeBuilder, TypeName.get(controller.asType()), hasBeanDeps);

    List<VariableElement> routeConfigParams =
        RouteProviderHeaderCodegen.collectStartupRouteConfigParams(methods);
    boolean needsStartupConfig =
        (!hasBeanDeps && !ctorParams.isEmpty()) || !routeConfigParams.isEmpty();
    if (needsStartupConfig) {
      typeBuilder.addMethod(RouteProviderHeaderCodegen.buildNoArgConfigureForwarder(routerClass));
    }

    MethodSpec.Builder configureMethod =
        MethodSpec.methodBuilder("configure")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addParameter(routerClass, "router");
    if (needsStartupConfig) {
      configureMethod.addParameter(ConfigCodegen.CONFIG_CLASS, "startupConfig");
    }

    RouteProviderHeaderCodegen.emitControllerResolution(
        typeBuilder, configureMethod, controller, ctorParams, hasBeanDeps, processingEnv);
    Map<VariableElement, String> startupRouteVars =
        RouteProviderHeaderCodegen.bindStartupRouteConfigParams(
            configureMethod, routeConfigParams, processingEnv);

    MediaContext mediaContext = mediaProcessor.collectMediaTypes(typeBuilder, controller, methods);
    Optional<Boolean> hasScopedOpt =
        ExceptionHandlerCodegen.prepareScopedHandlers(
            typeBuilder, controller, mediaContext, mediaProcessor, processingEnv);
    if (hasScopedOpt.isEmpty()) {
      return null;
    }

    String basePath =
        Optional.ofNullable(controller.getAnnotation(Path.class)).map(Path::value).orElse("");
    ProviderContext providerCtx =
        new ProviderContext(
            typeBuilder,
            configureMethod,
            basePath,
            mediaContext,
            startupRouteVars,
            hasScopedOpt.get());
    for (var method : methods) {
      generateRoute(providerCtx, method);
    }

    typeBuilder.addMethod(configureMethod.build());
    JavaFile.builder(pkg, typeBuilder.build()).build().writeTo(processingEnv.getFiler());
    return hasBeanDeps;
  }

  private record ProviderEntry(TypeElement controller, ClassName providerClass) {}

  private void generateRoute(ProviderContext ctx, ExecutableElement method) {
    RouteMeta routeMeta = resolveRouteMeta(method);
    String fullPath = ctx.basePath() + routeMeta.subPath();
    validatePathParams(fullPath, method);

    CodeBlock.Builder lambdaBody = CodeBlock.builder();
    if (ctx.hasScopedExceptions()) {
      lambdaBody.beginControlFlow("try");
    }
    List<String> args = new ArrayList<>();
    boolean methodNeedsConfig =
        processParameters(
            lambdaBody,
            args,
            method,
            ctx.mediaContext(),
            ctx.startupRouteVars(),
            ctx.typeBuilder());

    CodeBlock methodCall =
        CodeBlock.of("controller.$L($L)", method.getSimpleName(), String.join(", ", args));
    processReturn(lambdaBody, method, methodCall, ctx.mediaContext());
    if (ctx.hasScopedExceptions()) {
      lambdaBody.nextControlFlow("catch (Throwable kestrelThrown)");
      lambdaBody.beginControlFlow(
          "if (!handleControllerException(controller, kestrelThrown, req, res))");
      lambdaBody.addStatement("rethrowUnhandled(kestrelThrown)");
      lambdaBody.endControlFlow();
      lambdaBody.endControlFlow();
    }

    CodeBlock lambda =
        CodeBlock.builder()
            .add(methodNeedsConfig ? "(req, res, config) -> {\n" : "(req, res) -> {\n")
            .indent()
            .add(lambdaBody.build())
            .unindent()
            .add("}")
            .build();

    ctx.configureMethod().addCode("router.$L($S, $L);\n", routeMeta.verb(), fullPath, lambda);
  }

  private boolean processParameters(
      CodeBlock.Builder body,
      List<String> args,
      ExecutableElement method,
      MediaContext context,
      Map<VariableElement, String> startupRouteVars,
      TypeSpec.Builder typeBuilder) {
    boolean needsConfig = false;
    for (VariableElement param : method.getParameters()) {
      String argName = param.getSimpleName().toString();
      TypeName type = TypeName.get(param.asType());

      Value valueAnno = param.getAnnotation(Value.class);
      PathParam pathAnno = param.getAnnotation(PathParam.class);
      QueryParam queryAnno = param.getAnnotation(QueryParam.class);
      Body bodyAnno = param.getAnnotation(Body.class);

      if (startupRouteVars.containsKey(param)) {
        argName = startupRouteVars.get(param);
      } else if (valueAnno != null) {
        needsConfig = true;
        ConfigCodegen.emitValueInjection(body, argName, "config", param, valueAnno, processingEnv);
      } else if (pathAnno != null) {
        generateLookup(body, "pathParam", pathAnno.value(), argName, type, false);
        emitParameterValidations(body, param, argName, typeBuilder);
      } else if (queryAnno != null) {
        generateLookup(body, "queryParam", queryAnno.value(), argName, type, true);
        emitParameterValidations(body, param, argName, typeBuilder);
      } else if (bodyAnno != null) {
        String fieldName = context.typeToField.get(param.asType().toString());
        MediaGenerator gen = context.typeToGenerator.get(param.asType().toString());
        if (gen != null) {
          body.add("var $L = $L;\n", argName, gen.generateRead(fieldName, "req", param.asType()));
          emitParameterValidations(body, param, argName, typeBuilder);
        }
      } else if (type.toString().contains("KestrelResponse")) {
        argName = "res";
      } else if (type.toString().contains("KestrelRequest")) {
        argName = "req";
      }
      args.add(argName);
    }
    return needsConfig;
  }

  private void emitParameterValidations(
      CodeBlock.Builder body, VariableElement param, String argName, TypeSpec.Builder typeBuilder) {
    for (ParameterValidatorGenerator validator : paramValidators) {
      validator.generateParameterValidation(param, argName, typeBuilder).ifPresent(body::add);
    }
  }

  private record ProviderContext(
      TypeSpec.Builder typeBuilder,
      MethodSpec.Builder configureMethod,
      String basePath,
      MediaContext mediaContext,
      Map<VariableElement, String> startupRouteVars,
      boolean hasScopedExceptions) {}

  private void processReturn(
      CodeBlock.Builder body,
      ExecutableElement method,
      CodeBlock methodCall,
      MediaContext context) {
    TypeMirror returnType = method.getReturnType();
    if (MediaProcessor.isResponseType(returnType)) {
      MediaProcessor.generateResponseWrite(body, methodCall, returnType, context);
      return;
    }
    boolean isOptional = returnType.toString().startsWith("java.util.Optional");
    TypeMirror actualType = unwrapOptional(returnType);
    MediaGenerator gen = context.typeToGenerator.get(actualType.toString());
    String fieldName = context.typeToField.get(actualType.toString());

    if (isOptional) {
      body.add("var resultOpt = $L;\n", methodCall);
      body.beginControlFlow("if (resultOpt.isPresent())");
      generateWrite(body, method, gen, fieldName, actualType, CodeBlock.of("resultOpt.get()"));
      body.nextControlFlow("else");
      body.addStatement("res.notFound()");
      body.endControlFlow();
    } else if (returnType.getKind() == TypeKind.VOID) {
      body.addStatement("$L", methodCall);
      if (!hasKestrelResponseParam(method)) {
        body.addStatement("res.noContent()");
      }
    } else {
      generateWrite(body, method, gen, fieldName, returnType, methodCall);
    }
  }

  private TypeMirror unwrapOptional(TypeMirror type) {
    if (type.toString().startsWith("java.util.Optional")) {
      if (type instanceof DeclaredType dt && !dt.getTypeArguments().isEmpty()) {
        return dt.getTypeArguments().get(0);
      }
    }
    return type;
  }

  private boolean hasKestrelResponseParam(ExecutableElement method) {
    return method.getParameters().stream()
        .anyMatch(p -> TypeName.get(p.asType()).toString().contains("KestrelResponse"));
  }

  private void generateWrite(
      CodeBlock.Builder body,
      ExecutableElement method,
      MediaGenerator gen,
      String fieldName,
      TypeMirror type,
      CodeBlock value) {
    if ("io.kestrel.ProblemDetail".equals(type.toString())) {
      body.addStatement("res.problem($L)", value);
      return;
    }
    if (gen != null) {
      int status = method.getAnnotation(Post.class) != null ? 201 : 200;
      body.addStatement("res.status($L)", status);
      body.add(gen.generateWrite(fieldName, "res", value));
    }
  }

  private void generateLookup(
      CodeBlock.Builder body, String method, String key, String var, TypeName type, boolean opt) {
    TypeName typeToLookup = type.isPrimitive() ? type.box() : type;
    if (opt) {
      if (type.toString().startsWith("java.util.Optional")) {
        ParameterizedTypeName ptn = (ParameterizedTypeName) type;
        TypeName genericType = ptn.typeArguments().get(0);
        body.add("$T $L = req.$L($S, $T.class);\n", type, var, method, key, genericType);
      } else {
        body.add(
            "$T $L = req.$L($S, $T.class).orElse(null);\n", type, var, method, key, typeToLookup);
      }
    } else {
      body.add(
          "$T $L = req.$L($S, $T.class).orElseThrow();\n", type, var, method, key, typeToLookup);
    }
  }

  private void validatePathParams(String path, ExecutableElement method) {
    Set<String> placeholders = new HashSet<>();
    Matcher m = Pattern.compile("\\{([^}]+)\\}").matcher(path);
    while (m.find()) {
      placeholders.add(m.group(1));
    }
    Set<String> annos =
        method.getParameters().stream()
            .filter(p -> p.getAnnotation(PathParam.class) != null)
            .map(p -> p.getAnnotation(PathParam.class).value())
            .collect(Collectors.toSet());
    if (!placeholders.equals(annos)) {
      processingEnv
          .getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR, "Path mismatch: " + placeholders + " vs " + annos, method);
    }
  }

  private RouteMeta resolveRouteMeta(ExecutableElement m) {
    if (m.getAnnotation(Post.class) != null) {
      return new RouteMeta("post", m.getAnnotation(Post.class).value());
    }
    if (m.getAnnotation(Put.class) != null) {
      return new RouteMeta("put", m.getAnnotation(Put.class).value());
    }
    if (m.getAnnotation(Delete.class) != null) {
      return new RouteMeta("delete", m.getAnnotation(Delete.class).value());
    }
    if (m.getAnnotation(Patch.class) != null) {
      return new RouteMeta("patch", m.getAnnotation(Patch.class).value());
    }
    Get g = m.getAnnotation(Get.class);
    return new RouteMeta("get", g != null ? g.value() : "/");
  }

  private record RouteMeta(String verb, String subPath) {}
}
