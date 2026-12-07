package io.kestrel.aot.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.annotation.processing.RoundEnvironment;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;

import io.kestrel.aot.KestrelAotExtension;
import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.Bulkhead;
import io.kestrel.aot.annotations.ConfigPrefix;
import io.kestrel.aot.annotations.CookieParam;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.ExceptionHandler;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.HeaderParam;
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
import io.kestrel.aot.api.RouteGuardGenerator;
import io.kestrel.aot.support.ElementSupport;
import io.kestrel.aot.support.MediaSupport;
import io.kestrel.aot.support.RouteMetadata;

import com.google.auto.service.AutoService;
import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.MethodSpec;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

@AutoService(KestrelAotExtension.class)
public class RouteAnnotationExtension implements KestrelAotExtension {

  private @Nullable ProcessingEnvironment processingEnv;
  private boolean hasErrors;
  private final Map<TypeElement, List<ExecutableElement>> routesToProcess = new HashMap<>();
  private final List<ProviderEntry> generatedProviderEntries = new ArrayList<>();
  private final List<RouteGuardGenerator> routeGuardGenerators = new ArrayList<>();
  private @Nullable MediaProcessor mediaProcessor;
  private @Nullable RouteParameterCodegen parameterCodegen;

  @Override
  public int order() {
    return 1000;
  }

  @Override
  public void init(ProcessingEnvironment processingEnv) {
    this.processingEnv = processingEnv;
    List<MediaGenerator> mediaGenerators = MediaSupport.loadMediaGenerators(processingEnv);
    this.mediaProcessor = new MediaProcessor(processingEnv, mediaGenerators);
    List<ParameterValidatorGenerator> paramValidators = new ArrayList<>();
    for (ParameterValidatorGenerator validator :
        ServiceLoader.load(ParameterValidatorGenerator.class, getClass().getClassLoader())) {
      validator.init(processingEnv);
      paramValidators.add(validator);
    }
    routeGuardGenerators.clear();
    for (RouteGuardGenerator guard :
        ServiceLoader.load(RouteGuardGenerator.class, getClass().getClassLoader())) {
      guard.init(processingEnv);
      routeGuardGenerators.add(guard);
    }
    routeGuardGenerators.sort(
        Comparator.comparingInt(RouteGuardGenerator::order)
            .thenComparing(g -> g.getClass().getName()));
    this.parameterCodegen =
        new RouteParameterCodegen(processingEnv, paramValidators, routeGuardGenerators);
  }

  private RouteParameterCodegen requireParameterCodegen() {
    return java.util.Objects.requireNonNull(parameterCodegen);
  }

  private MediaProcessor requireMediaProcessor() {
    return java.util.Objects.requireNonNull(mediaProcessor);
  }

  private ProcessingEnvironment requireEnv() {
    return java.util.Objects.requireNonNull(processingEnv);
  }

  @Override
  public boolean hasErrors() {
    return hasErrors;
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
        HeaderParam.class.getName(),
        CookieParam.class.getName(),
        Body.class.getName(),
        Bulkhead.class.getName(),
        Value.class.getName(),
        ConfigPrefix.class.getName(),
        ExceptionHandler.class.getName(),
        Inject.class.getName(),
        Text.class.getName(),
        "io.kestrel.aot.annotations.Pagination",
        "io.kestrel.aot.annotations.Sse",
        "io.kestrel.aot.annotations.Multipart",
        "io.kestrel.aot.annotations.Part",
        "io.kestrel.json.Json");
  }

  @Override
  public void analyze(RoundEnvironment roundEnv) {
    List<Class<? extends java.lang.annotation.Annotation>> verbs =
        List.of(Get.class, Post.class, Put.class, Delete.class, Patch.class);
    for (var verb : verbs) {
      for (Element element : roundEnv.getElementsAnnotatedWith(verb)) {
        if (element instanceof ExecutableElement method
            && method.getEnclosingElement() instanceof TypeElement controller
            && controller.getKind() != ElementKind.INTERFACE) {
          List<ExecutableElement> list =
              routesToProcess.computeIfAbsent(controller, k -> new ArrayList<>());
          if (!list.contains(method)) {
            list.add(method);
          }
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
    if (RouteValidation.validateAllRoutes(sortedEntries, requireEnv())) {
      hasErrors = true;
    }

    List<String> serviceProviders = new ArrayList<>();
    for (var entry : sortedEntries) {
      TypeElement controller = entry.getKey();
      String pkg =
          requireEnv().getElementUtils().getPackageOf(controller).getQualifiedName().toString();
      String cls = ElementSupport.enclosingSafeName(controller, "_RouteProvider");
      List<TypeElement> required = collectRequiredBeans(controller, entry.getValue());
      Map<String, OptionalFallback> fallbacks =
          collectOptionalFallbacks(controller, entry.getValue(), required);
      List<TypeElement> allCollaborators = new ArrayList<>(required);
      fallbacks.values().forEach(f -> allCollaborators.add(f.type()));

      Boolean hasBeanDeps =
          writeRouteProvider(controller, entry.getValue(), allCollaborators, pkg, cls);
      if (hasBeanDeps != null) {
        generatedProviderEntries.add(
            new ProviderEntry(controller, ClassName.get(pkg, cls), required, fallbacks));
        if (!hasBeanDeps && allCollaborators.isEmpty()) {
          serviceProviders.add(pkg.isEmpty() ? cls : pkg + "." + cls);
        }
      }
    }
    if (!serviceProviders.isEmpty()) {
      RouteProviderHeaderCodegen.writeServiceFile(requireEnv(), serviceProviders);
    }
  }

  @Override
  public Set<TypeElement> requiredBeans() {
    Set<TypeElement> beans = new LinkedHashSet<>();
    for (ProviderEntry entry : generatedProviderEntries) {
      beans.add(entry.controller());
      beans.addAll(entry.requiredCollaborators());
    }
    return beans;
  }

  @Override
  public List<CodeBlock> contributeToApplication(String builderVar) {
    return contributeToApplication(builderVar, null);
  }

  @Override
  public List<CodeBlock> contributeToApplication(
      String builderVar, @Nullable BeanWiringContext wiring) {
    List<CodeBlock> contributions = new ArrayList<>();
    Map<String, String> hoistedFallbacks = new HashMap<>();
    int fallbackCounter = 0;
    for (ProviderEntry entry : generatedProviderEntries) {
      for (OptionalFallback fb : entry.optionalFallbacks().values()) {
        String fqn = fb.type().getQualifiedName().toString();
        if (wiring != null
            && wiring.resolveOptional(fb.type()).isEmpty()
            && !hoistedFallbacks.containsKey(fqn)) {
          String varName = "kestrelGuardFallback" + fallbackCounter++;
          contributions.add(CodeBlock.of("var $L = $L;\n", varName, fb.fallbackExpr()));
          hoistedFallbacks.put(fqn, varName);
        }
      }
      CodeBlock stmt = buildProviderRegistration(builderVar, entry, wiring, hoistedFallbacks);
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

  private CodeBlock buildProviderRegistration(
      String builderVar,
      ProviderEntry entry,
      @Nullable BeanWiringContext wiring,
      Map<String, String> hoistedFallbacks) {
    if (wiring == null) {
      return CodeBlock.of("$L.routes(new $T());\n", builderVar, entry.providerClass());
    }
    CodeBlock.Builder call =
        CodeBlock.builder()
            .add(
                "$L.routes(new $T($L",
                builderVar,
                entry.providerClass(),
                wiring.resolve(entry.controller()));
    for (TypeElement collab : entry.requiredCollaborators()) {
      call.add(", $L", wiring.resolve(collab));
    }
    for (OptionalFallback fb : entry.optionalFallbacks().values()) {
      String fqn = fb.type().getQualifiedName().toString();
      CodeBlock resolved =
          wiring
              .resolveOptional(fb.type())
              .orElseGet(
                  () ->
                      CodeBlock.of(
                          "$L", java.util.Objects.requireNonNull(hoistedFallbacks.get(fqn))));
      call.add(", $L", resolved);
    }
    return call.add("));\n").build();
  }

  private List<TypeElement> collectRequiredBeans(
      TypeElement controller, List<ExecutableElement> methods) {
    Map<String, TypeElement> byName = new HashMap<>();
    for (RouteGuardGenerator guard : routeGuardGenerators) {
      for (TypeElement bean : guard.requiredBeans(controller, methods)) {
        byName.putIfAbsent(bean.getQualifiedName().toString(), bean);
      }
    }
    return byName.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .map(Map.Entry::getValue)
        .toList();
  }

  private Map<String, OptionalFallback> collectOptionalFallbacks(
      TypeElement controller, List<ExecutableElement> methods, List<TypeElement> required) {
    Set<String> requiredFqns = new LinkedHashSet<>();
    required.forEach(r -> requiredFqns.add(r.getQualifiedName().toString()));
    Map<String, OptionalFallback> map = new LinkedHashMap<>();
    for (RouteGuardGenerator guard : routeGuardGenerators) {
      for (var entry : guard.optionalBeanFallbacks(controller, methods).entrySet()) {
        String fqn = entry.getKey().getQualifiedName().toString();
        if (!requiredFqns.contains(fqn)) {
          map.putIfAbsent(fqn, new OptionalFallback(entry.getKey(), entry.getValue()));
        }
      }
    }
    return map;
  }

  private @Nullable Boolean writeRouteProvider(
      TypeElement controller,
      List<ExecutableElement> methods,
      List<TypeElement> collaborators,
      String pkg,
      String cls)
      throws IOException {
    Optional<List<? extends VariableElement>> ctorParamsOpt =
        ConfigCodegen.resolveControllerConstructor(controller, requireEnv());
    if (ctorParamsOpt.isEmpty()) {
      return null;
    }
    List<? extends VariableElement> ctorParams = ctorParamsOpt.get();
    boolean hasBeanDeps = ctorParams.stream().anyMatch(p -> !ConfigCodegen.isBuiltInConfigParam(p));

    ClassName routerClass = ClassName.get("io.kestrel", "Router");
    TypeSpec.Builder typeBuilder =
        TypeSpec.classBuilder(cls)
            .addAnnotation(ElementSupport.generatedAnnotation())
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(ClassName.get("io.kestrel", "RouteProvider"));
    RouteProviderHeaderCodegen.ConstructorBuilders ctorBuilders =
        RouteProviderHeaderCodegen.prepareConstructors(
            typeBuilder, TypeName.get(controller.asType()), hasBeanDeps, collaborators);
    final Map<String, String> collaboratorFields = ctorBuilders.collaboratorFields();

    List<VariableElement> routeConfigParams =
        RouteProviderHeaderCodegen.collectStartupRouteConfigParams(methods);
    boolean needsStartupConfig =
        (!hasBeanDeps && !ctorParams.isEmpty()) || !routeConfigParams.isEmpty();
    if (needsStartupConfig) {
      typeBuilder.addMethod(RouteProviderHeaderCodegen.buildNoArgConfigureForwarder(routerClass));
    }
    MethodSpec.Builder configureMethod = buildConfigureMethod(routerClass, needsStartupConfig);
    RouteProviderHeaderCodegen.emitControllerResolution(
        typeBuilder, configureMethod, controller, ctorParams, hasBeanDeps, requireEnv());
    Map<VariableElement, String> startupRouteVars =
        RouteProviderHeaderCodegen.bindStartupRouteConfigParams(
            configureMethod, routeConfigParams, requireEnv());

    MediaContext mediaContext =
        requireMediaProcessor().collectMediaTypes(typeBuilder, controller, methods);
    Optional<Boolean> hasScopedOpt =
        ExceptionHandlerCodegen.prepareScopedHandlers(
            typeBuilder, controller, mediaContext, requireMediaProcessor(), requireEnv());
    if (hasScopedOpt.isEmpty()) {
      return null;
    }
    Map<ExecutableElement, String> bulkheadFields =
        BulkheadCodegen.prepareBulkheads(typeBuilder, controller, methods, requireEnv());
    RouteLambdaCodegen.RouteGenContext genCtx =
        new RouteLambdaCodegen.RouteGenContext(
            controller,
            typeBuilder,
            ctorBuilders.primaryCtor(),
            configureMethod,
            mediaContext,
            startupRouteVars,
            collaboratorFields,
            bulkheadFields,
            hasScopedOpt.get(),
            requireParameterCodegen(),
            routeGuardGenerators);
    emitAllRoutes(genCtx, methods);

    RouteProviderHeaderCodegen.finishConstructors(typeBuilder, ctorBuilders);
    typeBuilder.addMethod(configureMethod.build());
    JavaFile.builder(pkg, typeBuilder.build()).build().writeTo(requireEnv().getFiler());
    return hasBeanDeps;
  }

  private void emitAllRoutes(
      RouteLambdaCodegen.RouteGenContext genCtx, List<ExecutableElement> methods) {
    String basePath =
        Optional.ofNullable(genCtx.controller().getAnnotation(Path.class))
            .map(Path::value)
            .orElse("");
    for (ExecutableElement method : methods) {
      RouteValidation.RouteMeta routeMeta = RouteValidation.resolveRouteMeta(method);
      String fullPath = RouteMetadata.joinPaths(basePath, routeMeta.subPath());
      RouteValidation.validatePathParams(fullPath, method, requireEnv());
      RouteLambdaCodegen.emitRoute(genCtx, method, routeMeta.verb(), fullPath);
    }
  }

  private static MethodSpec.Builder buildConfigureMethod(
      ClassName routerClass, boolean needsStartupConfig) {
    MethodSpec.Builder configureMethod =
        MethodSpec.methodBuilder("configure")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addParameter(routerClass, "router");
    if (needsStartupConfig) {
      configureMethod.addParameter(ConfigCodegen.CONFIG_CLASS, "startupConfig");
    }
    return configureMethod;
  }

  private record OptionalFallback(TypeElement type, CodeBlock fallbackExpr) {}

  private record ProviderEntry(
      TypeElement controller,
      ClassName providerClass,
      List<TypeElement> requiredCollaborators,
      Map<String, OptionalFallback> optionalFallbacks) {}
}
