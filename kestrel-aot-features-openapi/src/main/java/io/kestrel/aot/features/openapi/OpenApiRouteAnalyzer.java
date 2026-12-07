package io.kestrel.aot.features.openapi;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

import io.kestrel.HttpMethod;
import io.kestrel.aot.annotations.Body;
import io.kestrel.aot.annotations.CookieParam;
import io.kestrel.aot.annotations.Delete;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.HeaderParam;
import io.kestrel.aot.annotations.Patch;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.Post;
import io.kestrel.aot.annotations.Put;
import io.kestrel.aot.annotations.QueryParam;
import io.kestrel.aot.annotations.Text;
import io.kestrel.aot.annotations.Value;
import io.kestrel.aot.features.openapi.OpenApiAotExtension.OpenApiSpec;
import io.kestrel.aot.openapi.ApiResponse;
import io.kestrel.aot.openapi.Operation;
import io.kestrel.aot.openapi.Schema;
import io.kestrel.aot.openapi.Tag;
import io.kestrel.openapi.OpenApiDocument;
import io.kestrel.openapi.OpenApiInfo;
import io.kestrel.openapi.OpenApiOperation;
import io.kestrel.openapi.OpenApiParameter;
import io.kestrel.openapi.OpenApiParameter.ParameterIn;
import io.kestrel.openapi.OpenApiRequestBody;
import io.kestrel.openapi.OpenApiResponse;
import io.kestrel.openapi.OpenApiSchema;
import io.kestrel.openapi.OpenApiSecurityScheme;
import io.kestrel.openapi.OpenApiServer;

import org.jspecify.annotations.Nullable;

/** Compile-time analyzer turning Kestrel controllers and routes into an {@link OpenApiDocument}. */
final class OpenApiRouteAnalyzer {

  private static final String VALID_ANN = "io.kestrel.aot.validation.Valid";
  private static final String AUTHENTICATED_ANN = "io.kestrel.aot.security.Authenticated";
  private static final String ROLES_ANN = "io.kestrel.aot.security.RolesAllowed";
  private static final String PERMS_ANN = "io.kestrel.aot.security.RequiresPermission";
  private static final String AUTHORIZE_ANN = "io.kestrel.aot.security.Authorize";
  private static final String RESPONSE_TYPE = "io.kestrel.Response";
  private static final String REQUEST_TYPE = "io.kestrel.KestrelRequest";
  private static final String KESTREL_RESPONSE_TYPE = "io.kestrel.KestrelResponse";
  private static final String PRINCIPAL_TYPE = "io.kestrel.security.Principal";
  private static final String CONFIG_REF_TYPE = "io.kestrel.ConfigRef";

  private final ProcessingEnvironment env;
  private final OpenApiSchemaExtractor schemaExtractor;

  OpenApiRouteAnalyzer(ProcessingEnvironment env) {
    this.env = env;
    this.schemaExtractor = new OpenApiSchemaExtractor(env);
  }

  OpenApiDocument analyze(OpenApiSpec spec, List<TypeElement> controllers) {
    OpenApiInfo info =
        OpenApiInfo.of(spec.title(), spec.version())
            .withDescription(spec.description().isEmpty() ? null : spec.description());
    OpenApiDocument.Builder docBuilder = OpenApiDocument.builder(info);
    for (String server : spec.servers()) {
      docBuilder = docBuilder.addServer(OpenApiServer.of(server));
    }

    boolean usesBearerSecurity = false;
    for (TypeElement controller : controllers) {
      for (ExecutableElement method : sortedRouteMethods(controller)) {
        if (isHidden(method)) {
          continue;
        }
        OpenApiOperation op = analyzeOperation(controller, method);
        if (!op.securitySchemes().isEmpty()) {
          usesBearerSecurity = true;
        }
        docBuilder = docBuilder.addOperation(op);
      }
    }

    if (usesBearerSecurity) {
      docBuilder = docBuilder.addSecurityScheme("bearerAuth", OpenApiSecurityScheme.bearerJwt());
    }
    for (Map.Entry<String, OpenApiSchema> entry : schemaExtractor.schemas().entrySet()) {
      docBuilder = docBuilder.addSchema(entry.getKey(), entry.getValue());
    }
    return docBuilder.build();
  }

  private List<ExecutableElement> sortedRouteMethods(TypeElement controller) {
    List<ExecutableElement> methods = new ArrayList<>();
    for (Element enclosed : controller.getEnclosedElements()) {
      if (enclosed.getKind() == ElementKind.METHOD
          && enclosed instanceof ExecutableElement method
          && resolveVerb(method) != null) {
        methods.add(method);
      }
    }
    methods.sort(Comparator.comparing(m -> m.getSimpleName().toString()));
    return methods;
  }

  private OpenApiOperation analyzeOperation(TypeElement controller, ExecutableElement method) {
    VerbBinding verb = java.util.Objects.requireNonNull(resolveVerb(method));
    String fullPath = normalizeFullPath(controller, verb.subPath());
    OpenApiOperation.Builder op = OpenApiOperation.builder(verb.method(), fullPath);
    op = applyOperationMetadata(controller, method, op);

    boolean hasValidatedInput = false;
    for (VariableElement param : method.getParameters()) {
      if (OpenApiSchemaExtractor.hasAnnotationFqn(param, VALID_ANN)) {
        hasValidatedInput = true;
      }
      for (OpenApiParameter paginationParam :
          OpenApiHttpPrimitivesSupport.paginationParameters(
              param, schemaExtractor.rawQualifiedName(param.asType()))) {
        op = op.addParameter(paginationParam);
      }
      if (param.getAnnotation(Body.class) != null) {
        op = op.requestBody(extractRequestBody(param));
      } else {
        OpenApiParameter parameter = extractParameter(param);
        if (parameter != null) {
          op = op.addParameter(parameter);
        }
      }
    }
    OpenApiRequestBody multipartBody =
        OpenApiHttpPrimitivesSupport.extractMultipartRequestBody(method, schemaExtractor);
    if (multipartBody != null) {
      op = op.requestBody(multipartBody);
    }

    boolean needsAuth = hasSecurity(controller, method);
    boolean needsForbidden = hasFineGrainedSecurity(controller, method);
    if (needsAuth) {
      op = op.addSecurityScheme("bearerAuth");
    }
    if (OpenApiHttpPrimitivesSupport.hasConditionalEtag(controller, method)) {
      op = op.addParameter(OpenApiHttpPrimitivesSupport.ifNoneMatchParameter());
    }
    for (OpenApiResponse resp :
        extractResponses(controller, method, hasValidatedInput, needsAuth, needsForbidden)) {
      op = op.addResponse(resp);
    }
    return op.build();
  }

  private OpenApiOperation.Builder applyOperationMetadata(
      TypeElement controller, ExecutableElement method, OpenApiOperation.Builder op) {
    Operation opAnn = method.getAnnotation(Operation.class);
    String opId =
        opAnn != null && !opAnn.operationId().isBlank()
            ? opAnn.operationId().trim()
            : controller.getSimpleName() + "." + method.getSimpleName();
    OpenApiOperation.Builder updated = op.operationId(opId);
    if (opAnn != null) {
      updated =
          updated
              .summary(opAnn.summary())
              .description(opAnn.description())
              .deprecated(opAnn.deprecated());
    }
    if (method.getAnnotation(Deprecated.class) != null) {
      updated = updated.deprecated(true);
    }
    for (String tag : resolveTags(controller, method, opAnn)) {
      updated = updated.addTag(tag);
    }
    return updated;
  }

  private List<String> resolveTags(
      TypeElement controller, ExecutableElement method, @Nullable Operation opAnn) {
    Set<String> tags = new LinkedHashSet<>();
    if (opAnn != null) {
      for (String tag : opAnn.tags()) {
        if (!tag.isBlank()) {
          tags.add(tag.trim());
        }
      }
    }
    Tag methodTag = method.getAnnotation(Tag.class);
    if (methodTag != null && !methodTag.value().isBlank()) {
      tags.add(methodTag.value().trim());
    }
    Tag classTag = controller.getAnnotation(Tag.class);
    if (classTag != null && !classTag.value().isBlank()) {
      tags.add(classTag.value().trim());
    }
    if (tags.isEmpty()) {
      tags.add(controller.getSimpleName().toString());
    }
    return List.copyOf(tags);
  }

  private @Nullable OpenApiParameter extractParameter(VariableElement param) {
    if (isFrameworkInjected(param)) {
      return null;
    }
    ParameterSpec spec = resolveParameterSpec(param);
    if (spec == null) {
      return null;
    }
    OpenApiSchema schema = schemaExtractor.extract(param.asType(), param);
    Schema schemaAnn = param.getAnnotation(Schema.class);
    String desc =
        schemaAnn != null && !schemaAnn.description().isBlank() ? schemaAnn.description() : null;
    return new OpenApiParameter(spec.name(), spec.in(), spec.required(), schema, desc);
  }

  private @Nullable ParameterSpec resolveParameterSpec(VariableElement param) {
    PathParam pathParam = param.getAnnotation(PathParam.class);
    if (pathParam != null) {
      return new ParameterSpec(pathParam.value(), ParameterIn.PATH, true);
    }
    QueryParam queryParam = param.getAnnotation(QueryParam.class);
    if (queryParam != null) {
      return new ParameterSpec(
          queryParam.value(),
          ParameterIn.QUERY,
          !OpenApiSchemaExtractor.isOptional(env, param.asType()));
    }
    HeaderParam headerParam = param.getAnnotation(HeaderParam.class);
    if (headerParam != null) {
      return new ParameterSpec(
          headerParam.value(),
          ParameterIn.HEADER,
          !OpenApiSchemaExtractor.isOptional(env, param.asType()));
    }
    CookieParam cookieParam = param.getAnnotation(CookieParam.class);
    if (cookieParam != null) {
      return new ParameterSpec(
          cookieParam.value(),
          ParameterIn.COOKIE,
          !OpenApiSchemaExtractor.isOptional(env, param.asType()));
    }
    return null;
  }

  private boolean isFrameworkInjected(VariableElement param) {
    if (param.getAnnotation(Value.class) != null) {
      return true;
    }
    String raw = schemaExtractor.rawQualifiedName(param.asType());
    if (OpenApiHttpPrimitivesSupport.isFrameworkInjected(param, raw)) {
      return true;
    }
    if (REQUEST_TYPE.equals(raw)
        || KESTREL_RESPONSE_TYPE.equals(raw)
        || PRINCIPAL_TYPE.equals(raw)
        || CONFIG_REF_TYPE.equals(raw)) {
      return true;
    }
    return "java.util.Optional".equals(raw)
        && param.asType() instanceof DeclaredType dt
        && !dt.getTypeArguments().isEmpty()
        && PRINCIPAL_TYPE.equals(
            schemaExtractor.rawQualifiedName(dt.getTypeArguments().getFirst()));
  }

  private OpenApiRequestBody extractRequestBody(VariableElement param) {
    OpenApiSchema schema = schemaExtractor.extract(param.asType(), param);
    String contentType =
        "java.lang.String".equals(schemaExtractor.rawQualifiedName(param.asType()))
            ? "text/plain"
            : "application/json";
    Schema schemaAnn = param.getAnnotation(Schema.class);
    String desc =
        schemaAnn != null && !schemaAnn.description().isBlank() ? schemaAnn.description() : null;
    return new OpenApiRequestBody(contentType, schema, true, desc);
  }

  private List<OpenApiResponse> extractResponses(
      TypeElement controller,
      ExecutableElement method,
      boolean hasValidatedInput,
      boolean needsAuth,
      boolean needsForbidden) {
    Map<Integer, OpenApiResponse> byStatus = new LinkedHashMap<>();
    TypeMirror unwrapped = unwrapResponseType(method.getReturnType());
    boolean isSse = OpenApiHttpPrimitivesSupport.isSseMethod(method);
    boolean isVoid = isVoidResponse(isSse, unwrapped);
    int defaultStatus = defaultPrimaryStatus(method, isVoid, isSse);
    String contentType =
        isSse ? "text/event-stream" : resolveResponseContentType(method, unwrapped);
    OpenApiSchema primarySchema =
        isSse ? OpenApiSchema.string() : (isVoid ? null : schemaExtractor.extract(unwrapped, null));

    int primaryStatus =
        applyExplicitResponses(
            method.getAnnotationsByType(ApiResponse.class),
            byStatus,
            isVoid,
            defaultStatus,
            contentType,
            primarySchema);
    byStatus.putIfAbsent(
        primaryStatus,
        new OpenApiResponse(
            primaryStatus,
            primaryDescription(isVoid, isSse, primaryStatus),
            isVoid ? null : contentType,
            primarySchema));

    addStandardErrorResponses(byStatus, hasValidatedInput, needsAuth, needsForbidden);
    if (OpenApiHttpPrimitivesSupport.isMultipartMethod(method, schemaExtractor)) {
      OpenApiHttpPrimitivesSupport.addMultipartErrorResponse(byStatus, schemaExtractor);
    }
    OpenApiHttpPrimitivesSupport.addConditionalCachingResponse(controller, method, byStatus);
    return List.copyOf(byStatus.values());
  }

  private static boolean isVoidResponse(boolean isSse, TypeMirror unwrapped) {
    return !isSse
        && (unwrapped.getKind() == TypeKind.VOID || "java.lang.Void".equals(unwrapped.toString()));
  }

  private static int defaultPrimaryStatus(ExecutableElement method, boolean isVoid, boolean isSse) {
    if (isVoid) {
      return 204;
    }
    return method.getAnnotation(Post.class) != null && !isSse ? 201 : 200;
  }

  private static String primaryDescription(boolean isVoid, boolean isSse, int primaryStatus) {
    if (isVoid) {
      return "No Content";
    }
    if (isSse) {
      return "Server-Sent Events stream";
    }
    return primaryStatus == 201 ? "Created" : "OK";
  }

  private void addStandardErrorResponses(
      Map<Integer, OpenApiResponse> byStatus,
      boolean hasValidatedInput,
      boolean needsAuth,
      boolean needsForbidden) {
    if (hasValidatedInput && !byStatus.containsKey(400)) {
      byStatus.put(
          400,
          new OpenApiResponse(
              400, "Bad Request", "application/problem+json", schemaExtractor.problemDetailRef()));
    }
    if (needsAuth && !byStatus.containsKey(401)) {
      byStatus.put(
          401,
          new OpenApiResponse(
              401, "Unauthorized", "application/problem+json", schemaExtractor.problemDetailRef()));
    }
    if (needsForbidden && !byStatus.containsKey(403)) {
      byStatus.put(
          403,
          new OpenApiResponse(
              403, "Forbidden", "application/problem+json", schemaExtractor.problemDetailRef()));
    }
  }

  private String resolveResponseContentType(ExecutableElement method, TypeMirror unwrapped) {
    if (method.getAnnotation(Text.class) != null) {
      return "text/plain";
    }
    if ("java.lang.String".equals(schemaExtractor.rawQualifiedName(unwrapped))
        && !OpenApiSchemaExtractor.hasAnnotationFqn(method, "io.kestrel.json.Json")) {
      return "text/plain";
    }
    return "application/json";
  }

  private TypeMirror unwrapResponseType(TypeMirror returnType) {
    if (RESPONSE_TYPE.equals(schemaExtractor.rawQualifiedName(returnType))
        && returnType instanceof DeclaredType dt
        && !dt.getTypeArguments().isEmpty()) {
      return dt.getTypeArguments().getFirst();
    }
    return returnType;
  }

  private static int applyExplicitResponses(
      ApiResponse[] explicit,
      Map<Integer, OpenApiResponse> byStatus,
      boolean isVoid,
      int defaultStatus,
      String contentType,
      @Nullable OpenApiSchema primarySchema) {
    int primaryStatus = defaultStatus;
    for (ApiResponse ann : explicit) {
      if (ann.status() >= 200 && ann.status() < 300 && !isVoid) {
        primaryStatus = ann.status();
        byStatus.put(
            ann.status(),
            new OpenApiResponse(
                ann.status(),
                ann.description().isBlank() ? "Success" : ann.description(),
                contentType,
                primarySchema));
      } else {
        byStatus.put(
            ann.status(),
            new OpenApiResponse(
                ann.status(),
                ann.description().isBlank() ? "Response " + ann.status() : ann.description(),
                null,
                null));
      }
    }
    return primaryStatus;
  }

  private static boolean isHidden(ExecutableElement method) {
    Operation op = method.getAnnotation(Operation.class);
    return op != null && op.hidden();
  }

  private static boolean hasSecurity(TypeElement controller, ExecutableElement method) {
    return hasAnyAnnotationFqn(controller, AUTHENTICATED_ANN, ROLES_ANN, PERMS_ANN, AUTHORIZE_ANN)
        || hasAnyAnnotationFqn(method, AUTHENTICATED_ANN, ROLES_ANN, PERMS_ANN, AUTHORIZE_ANN);
  }

  private static boolean hasFineGrainedSecurity(TypeElement controller, ExecutableElement method) {
    return hasAnyAnnotationFqn(controller, ROLES_ANN, PERMS_ANN, AUTHORIZE_ANN)
        || hasAnyAnnotationFqn(method, ROLES_ANN, PERMS_ANN, AUTHORIZE_ANN);
  }

  private static boolean hasAnyAnnotationFqn(Element element, String... fqns) {
    for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
      if (mirror.getAnnotationType().asElement() instanceof TypeElement annType) {
        String name = annType.getQualifiedName().toString();
        for (String fqn : fqns) {
          if (fqn.equals(name)) {
            return true;
          }
        }
      }
    }
    return false;
  }

  private static String normalizeFullPath(TypeElement controller, String subPath) {
    Path classPath = controller.getAnnotation(Path.class);
    String base = classPath != null ? classPath.value().trim() : "";
    String combined = base + "/" + subPath.trim();
    String normalized = combined.replaceAll("/+", "/");
    if (!normalized.startsWith("/")) {
      normalized = "/" + normalized;
    }
    return normalized.length() > 1 && normalized.endsWith("/")
        ? normalized.substring(0, normalized.length() - 1)
        : normalized;
  }

  private static @Nullable VerbBinding resolveVerb(ExecutableElement method) {
    Get get = method.getAnnotation(Get.class);
    if (get != null) {
      return new VerbBinding(HttpMethod.GET, get.value());
    }
    Post post = method.getAnnotation(Post.class);
    if (post != null) {
      return new VerbBinding(HttpMethod.POST, post.value());
    }
    Put put = method.getAnnotation(Put.class);
    if (put != null) {
      return new VerbBinding(HttpMethod.PUT, put.value());
    }
    Delete delete = method.getAnnotation(Delete.class);
    if (delete != null) {
      return new VerbBinding(HttpMethod.DELETE, delete.value());
    }
    Patch patch = method.getAnnotation(Patch.class);
    if (patch != null) {
      return new VerbBinding(HttpMethod.PATCH, patch.value());
    }
    return null;
  }

  private record VerbBinding(HttpMethod method, String subPath) {}

  private record ParameterSpec(String name, ParameterIn in, boolean required) {}
}
