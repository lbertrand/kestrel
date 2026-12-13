package io.kestrel.aot.features.httpclient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;

import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.HeaderParam;
import io.kestrel.aot.annotations.MediaMarker;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.QueryParam;
import io.kestrel.aot.api.MediaGenerator;
import io.kestrel.aot.features.httpclient.HttpClientAotExtension.ClientSpec;
import io.kestrel.aot.features.httpclient.HttpClientAotExtension.MethodSpec;
import io.kestrel.aot.support.ElementSupport;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.CodeBlock;
import com.palantir.javapoet.FieldSpec;
import com.palantir.javapoet.JavaFile;
import com.palantir.javapoet.TypeName;
import com.palantir.javapoet.TypeSpec;
import org.jspecify.annotations.Nullable;

/** Generates {@code *_HttpClientImpl} classes backed by {@code KestrelHttpClient}. */
final class HttpClientClassGenerator {

  private static final ClassName CLIENT_CLASS =
      ClassName.get("io.kestrel.httpclient", "KestrelHttpClient");
  private static final ClassName CONFIG_CLASS = ClassName.get("io.kestrel", "Config");
  private static final ClassName LIFECYCLE_CLASS =
      ClassName.get("io.kestrel", "LifecycleComponent");
  private static final ClassName SINGLETON_ANN =
      ClassName.get("io.kestrel.aot.annotations", "Singleton");
  private static final ClassName INJECT_ANN = ClassName.get("io.kestrel.aot.annotations", "Inject");
  private static final ClassName RETRY_POLICY_CLASS =
      ClassName.get("io.kestrel.httpclient", "RetryPolicy");
  private static final ClassName RUNTIME_BULKHEAD =
      ClassName.get("io.kestrel.concurrency", "Bulkhead");
  private static final String HTTP_CLIENT_RESPONSE = "io.kestrel.httpclient.HttpClientResponse";

  private final List<MediaGenerator> mediaGenerators;
  private final ProcessingEnvironment processingEnv;

  HttpClientClassGenerator(
      List<MediaGenerator> mediaGenerators, ProcessingEnvironment processingEnv) {
    this.mediaGenerators = mediaGenerators;
    this.processingEnv = processingEnv;
  }

  JavaFile generate(ClientSpec spec) {
    TypeElement iface = spec.interfaceType();
    String implName = ElementSupport.enclosingSafeName(iface, "_HttpClientImpl");

    TypeSpec.Builder typeBuilder =
        TypeSpec.classBuilder(implName)
            .addAnnotation(ElementSupport.generatedAnnotation())
            .addAnnotation(SINGLETON_ANN)
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addSuperinterface(TypeName.get(iface.asType()))
            .addSuperinterface(LIFECYCLE_CLASS)
            .addSuperinterface(AutoCloseable.class)
            .addField(CLIENT_CLASS, "client", Modifier.PRIVATE, Modifier.FINAL);

    addConstructors(typeBuilder, spec);
    addLifecycleMethods(typeBuilder);

    GenContext ctx = new GenContext(typeBuilder, iface, new LinkedHashMap<>());
    for (int i = 0; i < spec.methods().size(); i++) {
      emitMethod(ctx, spec.methods().get(i), i);
    }

    String pkg = processingEnv.getElementUtils().getPackageOf(iface).getQualifiedName().toString();
    return JavaFile.builder(pkg, typeBuilder.build()).build();
  }

  private void addConstructors(TypeSpec.Builder typeBuilder, ClientSpec spec) {
    com.palantir.javapoet.MethodSpec.Builder primary =
        com.palantir.javapoet.MethodSpec.constructorBuilder()
            .addAnnotation(INJECT_ANN)
            .addModifiers(Modifier.PUBLIC);
    boolean hasResilience =
        spec.retry() != null
            || spec.circuitBreaker() != null
            || spec.bulkhead() != null
            || spec.timeout() != null;
    if (!spec.configPrefix().isEmpty()) {
      primary.addParameter(CONFIG_CLASS, "config");
      if (!hasResilience) {
        primary.addStatement(
            "this.client = $T.fromConfig(config, $S)", CLIENT_CLASS, spec.configPrefix());
      } else {
        CodeBlock.Builder cfg = CodeBlock.builder().add("$T.builder()", CLIENT_CLASS);
        appendInterfaceResilience(cfg, spec);
        cfg.add(".applyConfig(config, $S).build()", spec.configPrefix());
        primary.addStatement("this.client = $T.create($L)", CLIENT_CLASS, cfg.build());
      }
    } else {
      CodeBlock.Builder cfg =
          CodeBlock.builder().add("$T.builder().baseUrl($S)", CLIENT_CLASS, spec.baseUrl());
      appendInterfaceResilience(cfg, spec);
      cfg.add(".build()");
      primary.addStatement("this.client = $T.create($L)", CLIENT_CLASS, cfg.build());
    }
    typeBuilder.addMethod(primary.build());

    typeBuilder.addMethod(
        com.palantir.javapoet.MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC)
            .addParameter(CLIENT_CLASS, "client")
            .addStatement(
                "this.client = $T.requireNonNull(client, $S)",
                java.util.Objects.class,
                "client must not be null")
            .build());
  }

  private static void appendInterfaceResilience(CodeBlock.Builder cfg, ClientSpec spec) {
    if (spec.timeout() != null) {
      cfg.add(".requestTimeout($L)", HttpClientResilienceValidator.durationExpr(spec.timeout()));
    }
    if (spec.retry() != null) {
      cfg.add(".retryPolicy($L)", HttpClientResilienceValidator.buildRetryExpr(spec.retry()));
    }
    if (spec.circuitBreaker() != null) {
      cfg.add(
          ".circuitBreaker($L)",
          HttpClientResilienceValidator.buildBreakerExpr(spec.circuitBreaker()));
    }
    if (spec.bulkhead() != null) {
      cfg.add(".bulkhead($L)", HttpClientResilienceValidator.buildBulkheadExpr(spec.bulkhead()));
    }
  }

  private void addLifecycleMethods(TypeSpec.Builder typeBuilder) {
    typeBuilder.addMethod(
        com.palantir.javapoet.MethodSpec.methodBuilder("start")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addStatement("this.client.start()")
            .build());
    typeBuilder.addMethod(
        com.palantir.javapoet.MethodSpec.methodBuilder("stop")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addParameter(Duration.class, "timeout")
            .addStatement("this.client.stop(timeout)")
            .build());
    typeBuilder.addMethod(
        com.palantir.javapoet.MethodSpec.methodBuilder("close")
            .addAnnotation(Override.class)
            .addModifiers(Modifier.PUBLIC)
            .addStatement("this.client.close()")
            .build());
  }

  private void emitMethod(GenContext ctx, MethodSpec methodSpec, int methodIndex) {
    ExecutableElement exec = methodSpec.element();
    com.palantir.javapoet.MethodSpec.Builder methodBuilder =
        com.palantir.javapoet.MethodSpec.overriding(exec)
            .addStatement(
                "var kestrelReq = this.client.$L($S)", methodSpec.verb(), methodSpec.path());

    if (methodSpec.timeout() != null) {
      methodBuilder.addStatement(
          "kestrelReq.timeout($L)",
          HttpClientResilienceValidator.durationExpr(methodSpec.timeout()));
    }
    if (methodSpec.retry() != null) {
      String retryField = "RETRY_" + methodIndex;
      ctx.typeBuilder()
          .addField(
              FieldSpec.builder(
                      RETRY_POLICY_CLASS,
                      retryField,
                      Modifier.PRIVATE,
                      Modifier.STATIC,
                      Modifier.FINAL)
                  .initializer(HttpClientResilienceValidator.buildRetryExpr(methodSpec.retry()))
                  .build());
      methodBuilder.addStatement("kestrelReq.retryPolicy($L)", retryField);
    }
    if (methodSpec.bulkhead() != null) {
      String bhField = "bulkhead_" + methodIndex;
      ctx.typeBuilder()
          .addField(
              FieldSpec.builder(RUNTIME_BULKHEAD, bhField, Modifier.PRIVATE, Modifier.FINAL)
                  .initializer(
                      HttpClientResilienceValidator.buildBulkheadExpr(methodSpec.bulkhead()))
                  .build());
      methodBuilder.addStatement("kestrelReq.bulkhead(this.$L)", bhField);
    }

    for (VariableElement param : exec.getParameters()) {
      emitParamBinding(ctx, exec, param, methodBuilder);
    }
    emitReturnInvocation(ctx, exec, methodBuilder);
    ctx.typeBuilder().addMethod(methodBuilder.build());
  }

  private void emitParamBinding(
      GenContext ctx,
      ExecutableElement exec,
      VariableElement param,
      com.palantir.javapoet.MethodSpec.Builder methodBuilder) {
    String name = param.getSimpleName().toString();
    PathParam pathParam = param.getAnnotation(PathParam.class);
    if (pathParam != null) {
      methodBuilder.addStatement("kestrelReq.pathParam($S, $L)", pathParam.value(), name);
      return;
    }
    QueryParam queryParam = param.getAnnotation(QueryParam.class);
    if (queryParam != null) {
      methodBuilder.addStatement("kestrelReq.queryParam($S, $L)", queryParam.value(), name);
      return;
    }
    HeaderParam headerParam = param.getAnnotation(HeaderParam.class);
    if (headerParam != null) {
      methodBuilder.addStatement("kestrelReq.header($S, $L)", headerParam.value(), name);
      return;
    }
    if (param.getAnnotation(Body.class) != null) {
      emitBodyParam(ctx, exec, param, name, methodBuilder);
      return;
    }
    processingEnv
        .getMessager()
        .printMessage(
            Diagnostic.Kind.ERROR,
            "@HttpClient parameter must be annotated with @PathParam, @QueryParam, @HeaderParam, or @Body: "
                + name,
            param);
  }

  private void emitBodyParam(
      GenContext ctx,
      ExecutableElement exec,
      VariableElement param,
      String paramName,
      com.palantir.javapoet.MethodSpec.Builder methodBuilder) {
    TypeMirror bodyType = param.asType();
    if ("java.lang.String".equals(bodyType.toString())) {
      methodBuilder.addStatement("kestrelReq.body($L)", paramName);
      return;
    }
    List<AnnotationMirror> markers = collectMediaMarkers(param, exec, ctx.iface(), bodyType);
    String fieldName = resolveCodec(ctx, bodyType, markers);
    if (fieldName != null) {
      methodBuilder.addStatement("kestrelReq.body($L, $L)", paramName, fieldName);
    } else {
      processingEnv
          .getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "No MediaGenerator supports @Body type "
                  + bodyType
                  + " (annotate the DTO, method, or @HttpClient interface with @Json, or use String)",
              param);
    }
  }

  private void emitReturnInvocation(
      GenContext ctx,
      ExecutableElement exec,
      com.palantir.javapoet.MethodSpec.Builder methodBuilder) {
    TypeMirror returnType = exec.getReturnType();
    if (returnType.getKind() == TypeKind.VOID) {
      methodBuilder.addStatement("kestrelReq.send()");
      return;
    }
    String typeStr = returnType.toString();
    boolean isOptional = typeStr.startsWith("java.util.Optional<");
    boolean isHttpResponse = typeStr.startsWith(HTTP_CLIENT_RESPONSE + "<");
    TypeMirror innerType = unwrapSingleArg(returnType, isOptional || isHttpResponse);

    if ("java.lang.String".equals(innerType.toString())) {
      emitStringReturn(methodBuilder, isOptional, isHttpResponse);
      return;
    }
    List<AnnotationMirror> markers = collectMediaMarkers(null, exec, ctx.iface(), innerType);
    String fieldName = resolveCodec(ctx, innerType, markers);
    if (fieldName == null) {
      processingEnv
          .getMessager()
          .printMessage(
              Diagnostic.Kind.ERROR,
              "No MediaGenerator supports return type "
                  + returnType
                  + " (annotate the DTO, method, or @HttpClient interface with @Json, or use String)",
              exec);
      return;
    }
    if (isHttpResponse) {
      methodBuilder.addStatement("return kestrelReq.exchange($L)", fieldName);
    } else if (isOptional) {
      methodBuilder.addStatement("return kestrelReq.sendOptional($L)", fieldName);
    } else {
      methodBuilder.addStatement("return kestrelReq.send($L)", fieldName);
    }
  }

  private void emitStringReturn(
      com.palantir.javapoet.MethodSpec.Builder methodBuilder,
      boolean isOptional,
      boolean isHttpResponse) {
    if (isHttpResponse) {
      methodBuilder.addStatement("return kestrelReq.exchange()");
    } else if (isOptional) {
      methodBuilder.addStatement("return kestrelReq.sendOptionalString()");
    } else {
      methodBuilder.addStatement("return kestrelReq.sendString()");
    }
  }

  private @Nullable String resolveCodec(
      GenContext ctx, TypeMirror targetType, List<AnnotationMirror> markers) {
    String typeKey = targetType.toString();
    for (MediaGenerator gen : mediaGenerators) {
      if (gen.supports(targetType, markers)) {
        CodecKey key = new CodecKey(typeKey, gen.getClass().getName());
        String existing = ctx.codecFields().get(key);
        if (existing != null) {
          return existing;
        }
        String fieldName = "CODEC_" + ctx.codecFields().size();
        Optional<FieldSpec> fieldOpt = gen.generateStaticField(fieldName, targetType);
        if (fieldOpt.isPresent()) {
          ctx.typeBuilder().addField(fieldOpt.get());
          ctx.codecFields().put(key, fieldName);
          return fieldName;
        }
      }
    }
    return null;
  }

  private List<AnnotationMirror> collectMediaMarkers(
      @Nullable VariableElement param,
      ExecutableElement method,
      TypeElement iface,
      TypeMirror targetType) {
    List<Element> hierarchy = new ArrayList<>(5);
    if (param != null) {
      hierarchy.add(param);
    }
    hierarchy.add(method);
    hierarchy.add(iface);
    addTypeElements(targetType, hierarchy);
    for (Element element : hierarchy) {
      List<AnnotationMirror> found = new ArrayList<>();
      for (AnnotationMirror ann : element.getAnnotationMirrors()) {
        if (ann.getAnnotationType().asElement().getAnnotation(MediaMarker.class) != null) {
          found.add(ann);
        }
      }
      if (!found.isEmpty()) {
        return found;
      }
    }
    return List.of();
  }

  private static void addTypeElements(TypeMirror type, List<Element> target) {
    if (type instanceof DeclaredType dt) {
      target.add(dt.asElement());
      for (TypeMirror typeArg : dt.getTypeArguments()) {
        addTypeElements(typeArg, target);
      }
    } else if (type instanceof ArrayType at) {
      addTypeElements(at.getComponentType(), target);
    }
  }

  private static TypeMirror unwrapSingleArg(TypeMirror type, boolean unwrap) {
    if (unwrap && type instanceof DeclaredType dt && !dt.getTypeArguments().isEmpty()) {
      return dt.getTypeArguments().getFirst();
    }
    return type;
  }

  private record CodecKey(String typeKey, String generatorClass) {}

  private record GenContext(
      TypeSpec.Builder typeBuilder, TypeElement iface, Map<CodecKey, String> codecFields) {}
}
