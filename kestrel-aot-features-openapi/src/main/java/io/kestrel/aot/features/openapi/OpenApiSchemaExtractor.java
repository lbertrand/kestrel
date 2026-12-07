package io.kestrel.aot.features.openapi;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;

import io.kestrel.aot.openapi.Schema;
import io.kestrel.openapi.OpenApiSchema;

import org.jspecify.annotations.Nullable;

/**
 * Extracts OpenAPI 3.1 schemas from compile-time {@link TypeMirror}s without runtime reflection.
 */
final class OpenApiSchemaExtractor {

  private static final String VAL_PREFIX = "io.kestrel.aot.validation.";
  private static final String NULLABLE_SHORT = "Nullable";

  private final ProcessingEnvironment env;
  private final Map<String, OpenApiSchema> schemas = new LinkedHashMap<>();
  private final Map<String, String> schemaNameByFqn = new LinkedHashMap<>();
  private final Set<String> activeTypes = new HashSet<>();

  OpenApiSchemaExtractor(ProcessingEnvironment env) {
    this.env = env;
  }

  Map<String, OpenApiSchema> schemas() {
    return Map.copyOf(schemas);
  }

  OpenApiSchema problemDetailRef() {
    if (!schemas.containsKey("ProblemDetail")) {
      Map<String, OpenApiSchema> props = new LinkedHashMap<>();
      props.put("type", OpenApiSchema.string().format("uri"));
      props.put("title", OpenApiSchema.string());
      props.put("status", OpenApiSchema.integer());
      props.put("detail", OpenApiSchema.string().nullable());
      props.put("instance", OpenApiSchema.string().nullable());
      schemas.put("ProblemDetail", OpenApiSchema.object(props, List.of("type", "title", "status")));
    }
    return OpenApiSchema.ref("ProblemDetail");
  }

  OpenApiSchema extract(TypeMirror type, @Nullable Element annotatedElement) {
    boolean optional = isOptional(env, type);
    TypeMirror effective = optional ? unwrapFirstTypeArg(type) : type;
    OpenApiSchema base = extractCore(effective);
    if (optional
        || isTypeNullable(type)
        || isTypeNullable(effective)
        || (annotatedElement != null && isNullable(annotatedElement))) {
      base = base.nullable();
    }
    if (annotatedElement != null) {
      base = applyElementMetadata(base, annotatedElement);
    }
    return base;
  }

  private OpenApiSchema extractCore(TypeMirror type) {
    OpenApiSchema primitive = extractPrimitive(type.getKind());
    if (primitive != null) {
      return primitive;
    }
    if (type instanceof ArrayType arrayType) {
      return OpenApiSchema.array(extract(arrayType.getComponentType(), null));
    }
    if (!(type instanceof DeclaredType declared)
        || !(declared.asElement() instanceof TypeElement typeEl)) {
      return OpenApiSchema.string();
    }
    String fqn = typeEl.getQualifiedName().toString();
    OpenApiSchema wellKnown = extractWellKnownType(fqn, declared);
    if (wellKnown != null) {
      return wellKnown;
    }
    if (typeEl.getKind() == ElementKind.ENUM) {
      return registerEnumSchema(typeEl, fqn);
    }
    return registerObjectSchema(typeEl, fqn);
  }

  private static @Nullable OpenApiSchema extractPrimitive(TypeKind kind) {
    return switch (kind) {
      case BOOLEAN -> OpenApiSchema.bool();
      case INT, SHORT, BYTE -> OpenApiSchema.integer();
      case LONG -> OpenApiSchema.int64();
      case FLOAT -> OpenApiSchema.number().format("float");
      case DOUBLE -> OpenApiSchema.number().format("double");
      case CHAR -> OpenApiSchema.string().minLength(1).maxLength(1);
      default -> null;
    };
  }

  private static final Set<String> COLLECTION_TYPES =
      Set.of("java.util.List", "java.util.Set", "java.util.Collection", "java.lang.Iterable");

  private @Nullable OpenApiSchema extractWellKnownType(String fqn, DeclaredType declared) {
    OpenApiSchema scalar = extractScalarWellKnown(fqn);
    if (scalar != null) {
      return scalar;
    }
    if (COLLECTION_TYPES.contains(fqn)) {
      TypeMirror itemType =
          declared.getTypeArguments().isEmpty() ? null : declared.getTypeArguments().getFirst();
      return OpenApiSchema.array(
          itemType == null ? OpenApiSchema.string() : extract(itemType, null));
    }
    if ("java.util.Map".equals(fqn)) {
      TypeMirror valType =
          declared.getTypeArguments().size() < 2 ? null : declared.getTypeArguments().get(1);
      return OpenApiSchema.map(valType == null ? OpenApiSchema.string() : extract(valType, null));
    }
    if ("io.kestrel.Page".equals(fqn) || "io.kestrel.CursorPage".equals(fqn)) {
      return extractPaginationEnvelope(fqn, declared);
    }
    return null;
  }

  private OpenApiSchema extractPaginationEnvelope(String fqn, DeclaredType declared) {
    TypeMirror itemType =
        declared.getTypeArguments().isEmpty() ? null : declared.getTypeArguments().getFirst();
    OpenApiSchema itemSchema = itemType == null ? OpenApiSchema.string() : extract(itemType, null);
    Map<String, OpenApiSchema> props = new LinkedHashMap<>();
    props.put("items", OpenApiSchema.array(itemSchema));
    if ("io.kestrel.Page".equals(fqn)) {
      props.put("offset", OpenApiSchema.integer());
      props.put("limit", OpenApiSchema.integer());
      props.put("total", OpenApiSchema.int64());
      props.put("hasMore", OpenApiSchema.bool());
      return OpenApiSchema.object(props, List.of("items", "offset", "limit", "total", "hasMore"));
    }
    props.put("nextCursor", OpenApiSchema.string().nullable());
    props.put("hasMore", OpenApiSchema.bool());
    return OpenApiSchema.object(props, List.of("items", "hasMore"));
  }

  private static @Nullable OpenApiSchema extractScalarWellKnown(String fqn) {
    return switch (fqn) {
      case "java.lang.String", "java.lang.CharSequence" -> OpenApiSchema.string();
      case "java.lang.Boolean" -> OpenApiSchema.bool();
      case "java.lang.Integer", "java.lang.Short", "java.lang.Byte" -> OpenApiSchema.integer();
      case "java.lang.Long", "java.math.BigInteger" -> OpenApiSchema.int64();
      case "java.lang.Float" -> OpenApiSchema.number().format("float");
      case "java.lang.Double", "java.math.BigDecimal" -> OpenApiSchema.number();
      default -> extractTemporalOrIdentifier(fqn);
    };
  }

  private static @Nullable OpenApiSchema extractTemporalOrIdentifier(String fqn) {
    return switch (fqn) {
      case "java.util.UUID" -> OpenApiSchema.string().format("uuid");
      case "java.time.Instant", "java.time.OffsetDateTime", "java.time.ZonedDateTime" ->
          OpenApiSchema.string().format("date-time");
      case "java.time.LocalDate" -> OpenApiSchema.string().format("date");
      case "java.time.LocalTime", "java.time.Duration" -> OpenApiSchema.string();
      case "java.net.URI", "java.net.URL" -> OpenApiSchema.string().format("uri");
      default -> null;
    };
  }

  private OpenApiSchema registerEnumSchema(TypeElement enumEl, String fqn) {
    String name = resolveSchemaName(enumEl, fqn);
    if (!schemas.containsKey(name)) {
      List<String> constants = new ArrayList<>();
      for (Element enclosed : enumEl.getEnclosedElements()) {
        if (enclosed.getKind() == ElementKind.ENUM_CONSTANT) {
          constants.add(enclosed.getSimpleName().toString());
        }
      }
      schemas.put(name, OpenApiSchema.enumOf(constants));
    }
    return OpenApiSchema.ref(name);
  }

  private OpenApiSchema registerObjectSchema(TypeElement typeEl, String fqn) {
    String name = resolveSchemaName(typeEl, fqn);
    if (schemas.containsKey(name) || !activeTypes.add(fqn)) {
      return OpenApiSchema.ref(name);
    }
    try {
      Map<String, OpenApiSchema> properties = new LinkedHashMap<>();
      List<String> required = new ArrayList<>();
      if (typeEl.getKind() == ElementKind.RECORD) {
        for (RecordComponentElement comp : typeEl.getRecordComponents()) {
          if (isHidden(comp)) {
            continue;
          }
          String propName = comp.getSimpleName().toString();
          OpenApiSchema propSchema = extract(comp.asType(), comp);
          properties.put(propName, propSchema);
          if (!propSchema.isNullable() && !isOptional(env, comp.asType())) {
            required.add(propName);
          }
        }
      } else {
        extractClassFields(typeEl, properties, required);
      }
      OpenApiSchema objectSchema = OpenApiSchema.object(properties, required);
      objectSchema = applyElementMetadata(objectSchema, typeEl);
      schemas.put(name, objectSchema);
      return OpenApiSchema.ref(name);
    } finally {
      activeTypes.remove(fqn);
    }
  }

  private void extractClassFields(
      TypeElement typeEl, Map<String, OpenApiSchema> properties, List<String> required) {
    for (Element enclosed : typeEl.getEnclosedElements()) {
      if (enclosed.getKind() == ElementKind.FIELD
          && enclosed instanceof VariableElement field
          && !field.getModifiers().contains(Modifier.STATIC)
          && !isHidden(field)) {
        String propName = field.getSimpleName().toString();
        OpenApiSchema propSchema = extract(field.asType(), field);
        properties.put(propName, propSchema);
        if (!propSchema.isNullable() && !isOptional(env, field.asType())) {
          required.add(propName);
        }
      }
    }
  }

  private OpenApiSchema applyElementMetadata(OpenApiSchema base, Element element) {
    OpenApiSchema result = base;
    Schema schemaAnn = element.getAnnotation(Schema.class);
    if (schemaAnn != null) {
      if (!schemaAnn.description().isBlank()) {
        result = result.description(schemaAnn.description());
      }
      if (!schemaAnn.example().isBlank()) {
        result = result.example(schemaAnn.example());
      }
      if (!schemaAnn.format().isBlank()) {
        result = result.format(schemaAnn.format());
      }
    }
    for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
      result = applyValidationAnnotation(result, mirror);
    }
    return result;
  }

  private static OpenApiSchema applyValidationAnnotation(
      OpenApiSchema schema, AnnotationMirror mirror) {
    if (!(mirror.getAnnotationType().asElement() instanceof TypeElement annType)) {
      return schema;
    }
    String fqn = annType.getQualifiedName().toString();
    if (!fqn.startsWith(VAL_PREFIX)) {
      return schema;
    }
    String shortName = fqn.substring(VAL_PREFIX.length());
    return switch (shortName) {
      case "NotBlank" -> schema.minLength(1);
      case "NotEmpty" -> "array".equals(schema.type()) ? schema.minItems(1) : schema.minLength(1);
      case "Email" -> schema.format("email");
      case "Positive" -> schema.exclusiveMinimum(BigDecimal.ZERO);
      case "PositiveOrZero" -> schema.minimum(BigDecimal.ZERO);
      default -> applyParameterizedConstraint(shortName, schema, mirror);
    };
  }

  private static OpenApiSchema applyParameterizedConstraint(
      String shortName, OpenApiSchema schema, AnnotationMirror mirror) {
    return switch (shortName) {
      case "Min" -> applyLongAttr(schema, mirror, true);
      case "Max" -> applyLongAttr(schema, mirror, false);
      case "Size" -> applySizeAttr(schema, mirror);
      case "Pattern" -> applyPatternAttr(schema, mirror);
      default -> schema;
    };
  }

  private static OpenApiSchema applyLongAttr(
      OpenApiSchema schema, AnnotationMirror mirror, boolean isMin) {
    Long value = readLongAttr(mirror, "value");
    if (value == null) {
      return schema;
    }
    return isMin ? schema.minimum(value) : schema.maximum(value);
  }

  private static OpenApiSchema applySizeAttr(OpenApiSchema schema, AnnotationMirror mirror) {
    Integer min = readIntAttr(mirror, "min");
    Integer max = readIntAttr(mirror, "max");
    OpenApiSchema updated = schema;
    boolean isArray = "array".equals(schema.type());
    if (min != null && min > 0) {
      updated = isArray ? updated.minItems(min) : updated.minLength(min);
    }
    if (max != null && max < Integer.MAX_VALUE) {
      updated = isArray ? updated.maxItems(max) : updated.maxLength(max);
    }
    return updated;
  }

  private static OpenApiSchema applyPatternAttr(OpenApiSchema schema, AnnotationMirror mirror) {
    String regex = readStringAttr(mirror, "regexp");
    return regex != null && !regex.isBlank() ? schema.pattern(regex) : schema;
  }

  private String resolveSchemaName(TypeElement typeEl, String fqn) {
    String existing = schemaNameByFqn.get(fqn);
    if (existing != null) {
      return existing;
    }
    String candidate = typeEl.getSimpleName().toString();
    String unique = candidate;
    int suffix = 2;
    while (schemaNameByFqn.containsValue(unique)) {
      unique = candidate + suffix++;
    }
    schemaNameByFqn.put(fqn, unique);
    return unique;
  }

  static boolean isOptional(ProcessingEnvironment env, TypeMirror type) {
    TypeMirror erased = env.getTypeUtils().erasure(type);
    return "java.util.Optional".equals(erased.toString());
  }

  String rawQualifiedName(TypeMirror type) {
    return env.getTypeUtils().erasure(type).toString();
  }

  static boolean hasAnnotationFqn(Element element, String fqn) {
    for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
      if (mirror.getAnnotationType().asElement() instanceof TypeElement annType
          && annType.getQualifiedName().toString().equals(fqn)) {
        return true;
      }
    }
    return false;
  }

  private static boolean isNullable(Element element) {
    return hasNullableMirror(element.getAnnotationMirrors());
  }

  private static boolean isTypeNullable(TypeMirror type) {
    return hasNullableMirror(type.getAnnotationMirrors());
  }

  private static boolean hasNullableMirror(List<? extends AnnotationMirror> mirrors) {
    for (AnnotationMirror mirror : mirrors) {
      if (mirror.getAnnotationType().asElement() instanceof TypeElement annType
          && NULLABLE_SHORT.equals(annType.getSimpleName().toString())) {
        return true;
      }
    }
    return false;
  }

  private static boolean isHidden(Element element) {
    Schema schema = element.getAnnotation(Schema.class);
    return schema != null && schema.hidden();
  }

  private static TypeMirror unwrapFirstTypeArg(TypeMirror type) {
    return type instanceof DeclaredType dt && !dt.getTypeArguments().isEmpty()
        ? dt.getTypeArguments().getFirst()
        : type;
  }

  private static @Nullable Integer readIntAttr(AnnotationMirror mirror, String name) {
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry :
        mirror.getElementValues().entrySet()) {
      if (entry.getKey().getSimpleName().toString().equals(name)
          && entry.getValue().getValue() instanceof Integer i) {
        return i;
      }
    }
    return null;
  }

  private static @Nullable Long readLongAttr(AnnotationMirror mirror, String name) {
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry :
        mirror.getElementValues().entrySet()) {
      if (entry.getKey().getSimpleName().toString().equals(name)
          && entry.getValue().getValue() instanceof Number n) {
        return n.longValue();
      }
    }
    return null;
  }

  private static @Nullable String readStringAttr(AnnotationMirror mirror, String name) {
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry :
        mirror.getElementValues().entrySet()) {
      if (entry.getKey().getSimpleName().toString().equals(name)
          && entry.getValue().getValue() instanceof String s) {
        return s;
      }
    }
    return null;
  }
}
