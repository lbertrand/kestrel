package io.kestrel.aot.features.openapi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.annotations.CacheControl;
import io.kestrel.aot.annotations.Multipart;
import io.kestrel.aot.annotations.Pagination;
import io.kestrel.aot.annotations.Part;
import io.kestrel.aot.annotations.Sse;
import io.kestrel.openapi.OpenApiParameter;
import io.kestrel.openapi.OpenApiParameter.ParameterIn;
import io.kestrel.openapi.OpenApiRequestBody;
import io.kestrel.openapi.OpenApiResponse;
import io.kestrel.openapi.OpenApiSchema;

import org.jspecify.annotations.Nullable;

/**
 * OpenAPI 3.1 metadata extraction support for Phase 34 HTTP primitives ({@link Pagination}, {@link
 * Sse}, {@link Multipart}, and {@link Part}).
 */
final class OpenApiHttpPrimitivesSupport {

  static final String PAGE_REQUEST_TYPE = "io.kestrel.PageRequest";
  static final String SSE_EMITTER_TYPE = "io.kestrel.http.SseEmitter";
  static final String MULTIPART_FORM_TYPE = "io.kestrel.http.MultipartForm";
  static final String MULTIPART_PART_TYPE = "io.kestrel.http.MultipartPart";

  private OpenApiHttpPrimitivesSupport() {}

  static boolean isFrameworkInjected(VariableElement param, String rawType) {
    return param.getAnnotation(Pagination.class) != null
        || param.getAnnotation(Part.class) != null
        || PAGE_REQUEST_TYPE.equals(rawType)
        || SSE_EMITTER_TYPE.equals(rawType)
        || MULTIPART_FORM_TYPE.equals(rawType);
  }

  static List<OpenApiParameter> paginationParameters(VariableElement param, String rawType) {
    Pagination ann = param.getAnnotation(Pagination.class);
    if (ann == null) {
      return List.of();
    }
    int defaultLimit = ann.defaultLimit();
    int maxLimit = ann.maxLimit();
    OpenApiSchema offsetSchema = OpenApiSchema.integer().minimum(0);
    OpenApiSchema limitSchema = OpenApiSchema.integer().minimum(1).maximum(maxLimit);
    return List.of(
        new OpenApiParameter(
            "offset", ParameterIn.QUERY, false, offsetSchema, "Zero-based item offset"),
        new OpenApiParameter(
            "limit",
            ParameterIn.QUERY,
            false,
            limitSchema,
            "Maximum items to return (default " + defaultLimit + ")"));
  }

  static boolean isSseMethod(ExecutableElement method) {
    return method.getAnnotation(Sse.class) != null;
  }

  static boolean isMultipartMethod(ExecutableElement method, OpenApiSchemaExtractor extractor) {
    if (method.getAnnotation(Multipart.class) != null) {
      return true;
    }
    for (VariableElement param : method.getParameters()) {
      if (param.getAnnotation(Part.class) != null
          || MULTIPART_FORM_TYPE.equals(extractor.rawQualifiedName(param.asType()))) {
        return true;
      }
    }
    return false;
  }

  static @Nullable OpenApiRequestBody extractMultipartRequestBody(
      ExecutableElement method, OpenApiSchemaExtractor extractor) {
    if (!isMultipartMethod(method, extractor)) {
      return null;
    }
    Map<String, OpenApiSchema> properties = new LinkedHashMap<>();
    List<String> required = new ArrayList<>();
    for (VariableElement param : method.getParameters()) {
      Part part = param.getAnnotation(Part.class);
      if (part == null) {
        continue;
      }
      String name = part.value().trim();
      String raw = extractor.rawQualifiedName(param.asType());
      boolean optional = isOptionalType(raw);
      OpenApiSchema partSchema = resolvePartSchema(param, raw, optional, extractor);
      if (!optional && !"java.util.List".equals(raw)) {
        required.add(name);
      }
      properties.put(name, partSchema);
    }
    OpenApiSchema schema = OpenApiSchema.object(properties, required);
    return new OpenApiRequestBody("multipart/form-data", schema, true, null);
  }

  static void addMultipartErrorResponse(
      Map<Integer, OpenApiResponse> byStatus, OpenApiSchemaExtractor extractor) {
    if (!byStatus.containsKey(413)) {
      byStatus.put(
          413,
          new OpenApiResponse(
              413, "Payload Too Large", "application/problem+json", extractor.problemDetailRef()));
    }
  }

  private static OpenApiSchema resolvePartSchema(
      VariableElement param, String raw, boolean optional, OpenApiSchemaExtractor extractor) {
    TypeMirror effective = unwrapOptional(param.asType(), raw);
    String effectiveRaw = extractor.rawQualifiedName(effective);
    OpenApiSchema base;
    if (MULTIPART_PART_TYPE.equals(effectiveRaw)) {
      base = OpenApiSchema.string().format("binary");
    } else if ("java.util.List".equals(effectiveRaw)
        && effective instanceof DeclaredType dt
        && !dt.getTypeArguments().isEmpty()
        && MULTIPART_PART_TYPE.equals(
            extractor.rawQualifiedName(dt.getTypeArguments().getFirst()))) {
      base = OpenApiSchema.array(OpenApiSchema.string().format("binary"));
    } else {
      base = extractor.extract(param.asType(), param);
    }
    return optional ? base.nullable() : base;
  }

  private static boolean isOptionalType(String raw) {
    return "java.util.Optional".equals(raw);
  }

  private static TypeMirror unwrapOptional(TypeMirror type, String raw) {
    if (isOptionalType(raw)
        && type instanceof DeclaredType dt
        && !dt.getTypeArguments().isEmpty()) {
      return dt.getTypeArguments().getFirst();
    }
    return type;
  }

  static boolean hasConditionalEtag(TypeElement controller, ExecutableElement method) {
    CacheControl ann = method.getAnnotation(CacheControl.class);
    if (ann == null) {
      ann = controller.getAnnotation(CacheControl.class);
    }
    return ann != null && ann.etag();
  }

  static OpenApiParameter ifNoneMatchParameter() {
    return new OpenApiParameter(
        "If-None-Match",
        ParameterIn.HEADER,
        false,
        OpenApiSchema.string(),
        "Optional ETag for conditional GET validation");
  }

  static void addConditionalCachingResponse(
      TypeElement controller, ExecutableElement method, Map<Integer, OpenApiResponse> byStatus) {
    if (hasConditionalEtag(controller, method)) {
      byStatus.putIfAbsent(304, new OpenApiResponse(304, "Not Modified", null, null));
    }
  }
}
