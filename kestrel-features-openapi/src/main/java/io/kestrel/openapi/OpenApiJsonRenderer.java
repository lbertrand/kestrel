package io.kestrel.openapi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Pure, deterministic, zero-reflection OpenAPI 3.1 JSON renderer. */
final class OpenApiJsonRenderer {

  private OpenApiJsonRenderer() {}

  static String render(OpenApiDocument document) {
    StringBuilder out = new StringBuilder(1024);
    out.append("{\n");
    indent(out, 1).append("\"openapi\": ").append(quote(OpenApiDocument.OPENAPI_VERSION));
    out.append(",\n");
    writeInfo(out, document.info());
    writeServers(out, document.servers());
    writePaths(out, document.operations());
    writeComponents(out, document.schemas(), document.securitySchemes());
    out.append('\n').append("}\n");
    return out.toString();
  }

  private static void writeInfo(StringBuilder out, OpenApiInfo info) {
    indent(out, 1).append("\"info\": {\n");
    indent(out, 2).append("\"title\": ").append(quote(info.title())).append(",\n");
    indent(out, 2).append("\"version\": ").append(quote(info.version()));
    if (info.description() != null) {
      out.append(",\n").append("    \"description\": ").append(quote(info.description()));
    }
    if (info.termsOfService() != null) {
      out.append(",\n").append("    \"termsOfService\": ").append(quote(info.termsOfService()));
    }
    out.append('\n');
    indent(out, 1).append("}");
  }

  private static void writeServers(StringBuilder out, List<OpenApiServer> servers) {
    if (servers.isEmpty()) {
      return;
    }
    out.append(",\n");
    indent(out, 1).append("\"servers\": [\n");
    for (int i = 0; i < servers.size(); i++) {
      OpenApiServer server = servers.get(i);
      indent(out, 2).append("{\n");
      indent(out, 3).append("\"url\": ").append(quote(server.url()));
      if (server.description() != null) {
        out.append(",\n");
        indent(out, 3).append("\"description\": ").append(quote(server.description()));
      }
      out.append('\n');
      indent(out, 2).append("}");
      if (i + 1 < servers.size()) {
        out.append(',');
      }
      out.append('\n');
    }
    indent(out, 1).append("]");
  }

  private static void writePaths(StringBuilder out, List<OpenApiOperation> operations) {
    Map<String, List<OpenApiOperation>> byPath = groupByPath(operations);
    out.append(",\n");
    indent(out, 1).append("\"paths\": {");
    if (byPath.isEmpty()) {
      out.append("}");
      return;
    }
    out.append('\n');
    int pathIdx = 0;
    for (Map.Entry<String, List<OpenApiOperation>> entry : byPath.entrySet()) {
      indent(out, 2).append(quote(entry.getKey())).append(": {\n");
      writePathOperations(out, entry.getValue());
      indent(out, 2).append("}");
      if (++pathIdx < byPath.size()) {
        out.append(',');
      }
      out.append('\n');
    }
    indent(out, 1).append("}");
  }

  private static void writePathOperations(StringBuilder out, List<OpenApiOperation> ops) {
    for (int i = 0; i < ops.size(); i++) {
      OpenApiOperation op = ops.get(i);
      indent(out, 3).append(quote(op.method().name().toLowerCase(Locale.ROOT))).append(": {\n");
      writeOperationBody(out, op);
      indent(out, 3).append("}");
      if (i + 1 < ops.size()) {
        out.append(',');
      }
      out.append('\n');
    }
  }

  private static void writeOperationBody(StringBuilder out, OpenApiOperation op) {
    boolean needComma = false;
    needComma = writeOptionalStringField(out, 4, "operationId", op.operationId(), needComma);
    needComma = writeOptionalStringField(out, 4, "summary", op.summary(), needComma);
    needComma = writeOptionalStringField(out, 4, "description", op.description(), needComma);
    if (!op.tags().isEmpty()) {
      needComma = commaIfNeeded(out, needComma);
      indent(out, 4).append("\"tags\": ");
      writeStringArray(out, op.tags());
    }
    if (op.deprecated()) {
      needComma = commaIfNeeded(out, needComma);
      indent(out, 4).append("\"deprecated\": true");
    }
    if (!op.parameters().isEmpty()) {
      needComma = commaIfNeeded(out, needComma);
      writeParameters(out, op.parameters());
    }
    if (op.requestBody() != null) {
      needComma = commaIfNeeded(out, needComma);
      writeRequestBody(out, op.requestBody());
    }
    if (!op.securitySchemes().isEmpty()) {
      needComma = commaIfNeeded(out, needComma);
      writeOperationSecurity(out, op.securitySchemes());
    }
    if (needComma) {
      out.append(",\n");
    }
    writeResponses(out, op.responses());
    out.append('\n');
  }

  private static void writeParameters(StringBuilder out, List<OpenApiParameter> params) {
    indent(out, 4).append("\"parameters\": [\n");
    for (int i = 0; i < params.size(); i++) {
      OpenApiParameter p = params.get(i);
      indent(out, 5).append("{\n");
      indent(out, 6).append("\"name\": ").append(quote(p.name())).append(",\n");
      indent(out, 6).append("\"in\": ").append(quote(p.in().wireName())).append(",\n");
      indent(out, 6).append("\"required\": ").append(p.required()).append(",\n");
      if (p.description() != null) {
        indent(out, 6).append("\"description\": ").append(quote(p.description())).append(",\n");
      }
      indent(out, 6).append("\"schema\": ");
      writeSchema(out, p.schema(), 6);
      out.append('\n');
      indent(out, 5).append("}");
      if (i + 1 < params.size()) {
        out.append(',');
      }
      out.append('\n');
    }
    indent(out, 4).append("]");
  }

  private static void writeRequestBody(StringBuilder out, OpenApiRequestBody body) {
    indent(out, 4).append("\"requestBody\": {\n");
    indent(out, 5).append("\"required\": ").append(body.required()).append(",\n");
    if (body.description() != null) {
      indent(out, 5).append("\"description\": ").append(quote(body.description())).append(",\n");
    }
    indent(out, 5).append("\"content\": {\n");
    indent(out, 6).append(quote(body.contentType())).append(": {\n");
    indent(out, 7).append("\"schema\": ");
    writeSchema(out, body.schema(), 7);
    out.append('\n');
    indent(out, 6).append("}\n");
    indent(out, 5).append("}\n");
    indent(out, 4).append("}");
  }

  private static void writeOperationSecurity(StringBuilder out, List<String> schemes) {
    indent(out, 4).append("\"security\": [\n");
    for (int i = 0; i < schemes.size(); i++) {
      indent(out, 5).append("{ ").append(quote(schemes.get(i))).append(": [] }");
      if (i + 1 < schemes.size()) {
        out.append(',');
      }
      out.append('\n');
    }
    indent(out, 4).append("]");
  }

  private static void writeResponses(StringBuilder out, List<OpenApiResponse> responses) {
    indent(out, 4).append("\"responses\": {\n");
    List<OpenApiResponse> effective =
        responses.isEmpty() ? List.of(new OpenApiResponse(200, "OK", null, null)) : responses;
    for (int i = 0; i < effective.size(); i++) {
      OpenApiResponse r = effective.get(i);
      indent(out, 5).append(quote(Integer.toString(r.statusCode()))).append(": {\n");
      indent(out, 6).append("\"description\": ").append(quote(r.description()));
      if (r.contentType() != null && r.schema() != null) {
        out.append(",\n");
        indent(out, 6).append("\"content\": {\n");
        indent(out, 7).append(quote(r.contentType())).append(": {\n");
        indent(out, 8).append("\"schema\": ");
        writeSchema(out, r.schema(), 8);
        out.append('\n');
        indent(out, 7).append("}\n");
        indent(out, 6).append("}");
      }
      out.append('\n');
      indent(out, 5).append("}");
      if (i + 1 < effective.size()) {
        out.append(',');
      }
      out.append('\n');
    }
    indent(out, 4).append("}");
  }

  private static void writeComponents(
      StringBuilder out,
      Map<String, OpenApiSchema> schemas,
      Map<String, OpenApiSecurityScheme> securitySchemes) {
    if (schemas.isEmpty() && securitySchemes.isEmpty()) {
      return;
    }
    out.append(",\n");
    indent(out, 1).append("\"components\": {\n");
    boolean needComma = false;
    if (!schemas.isEmpty()) {
      indent(out, 2).append("\"schemas\": {\n");
      int i = 0;
      for (Map.Entry<String, OpenApiSchema> entry : schemas.entrySet()) {
        indent(out, 3).append(quote(entry.getKey())).append(": ");
        writeSchema(out, entry.getValue(), 3);
        if (++i < schemas.size()) {
          out.append(',');
        }
        out.append('\n');
      }
      indent(out, 2).append("}");
      needComma = true;
    }
    if (!securitySchemes.isEmpty()) {
      if (needComma) {
        out.append(",\n");
      }
      writeSecuritySchemes(out, securitySchemes);
    }
    out.append('\n');
    indent(out, 1).append("}");
  }

  private static void writeSecuritySchemes(
      StringBuilder out, Map<String, OpenApiSecurityScheme> schemes) {
    indent(out, 2).append("\"securitySchemes\": {\n");
    int i = 0;
    for (Map.Entry<String, OpenApiSecurityScheme> entry : schemes.entrySet()) {
      OpenApiSecurityScheme s = entry.getValue();
      indent(out, 3).append(quote(entry.getKey())).append(": {\n");
      indent(out, 4).append("\"type\": ").append(quote(s.type()));
      appendOptStringField(out, 4, "scheme", s.scheme());
      appendOptStringField(out, 4, "bearerFormat", s.bearerFormat());
      appendOptStringField(out, 4, "in", s.in());
      appendOptStringField(out, 4, "name", s.parameterName());
      appendOptStringField(out, 4, "description", s.description());
      out.append('\n');
      indent(out, 3).append("}");
      if (++i < schemes.size()) {
        out.append(',');
      }
      out.append('\n');
    }
    indent(out, 2).append("}");
  }

  private static void writeSchema(StringBuilder out, OpenApiSchema schema, int level) {
    if (schema.ref() != null) {
      writeRefSchema(out, schema, level);
      return;
    }
    out.append("{\n");
    boolean needComma = writeSchemaTypeAndMeta(out, schema, level + 1);
    needComma = writeSchemaConstraints(out, schema, level + 1, needComma);
    writeSchemaComposite(out, schema, level + 1, needComma);
    out.append('\n');
    indent(out, level).append("}");
  }

  private static void writeRefSchema(StringBuilder out, OpenApiSchema schema, int level) {
    String refTarget = schema.ref();
    if (refTarget == null) {
      return;
    }
    if (!schema.isNullable()) {
      out.append("{ \"$ref\": ").append(quote(refTarget)).append(" }");
      return;
    }
    out.append("{\n");
    indent(out, level + 1).append("\"oneOf\": [\n");
    indent(out, level + 2).append("{ \"$ref\": ").append(quote(refTarget)).append(" },\n");
    indent(out, level + 2).append("{ \"type\": \"null\" }\n");
    indent(out, level + 1).append("]\n");
    indent(out, level).append("}");
  }

  private static boolean writeSchemaTypeAndMeta(
      StringBuilder out, OpenApiSchema schema, int level) {
    boolean needComma = false;
    if (schema.type() != null) {
      indent(out, level).append("\"type\": ");
      if (schema.isNullable()) {
        out.append('[').append(quote(schema.type())).append(", \"null\"]");
      } else {
        out.append(quote(schema.type()));
      }
      needComma = true;
    }
    needComma = writeOptionalStringField(out, level, "format", schema.format(), needComma);
    needComma =
        writeOptionalStringField(out, level, "description", schema.description(), needComma);
    needComma = writeOptionalStringField(out, level, "example", schema.example(), needComma);
    if (!schema.enumValues().isEmpty()) {
      needComma = commaIfNeeded(out, needComma);
      indent(out, level).append("\"enum\": ");
      writeStringArray(out, schema.enumValues());
    }
    return needComma;
  }

  private static boolean writeSchemaConstraints(
      StringBuilder out, OpenApiSchema schema, int level, boolean needComma) {
    boolean c = needComma;
    c = writeOptionalNumberField(out, level, "minLength", schema.minLength(), c);
    c = writeOptionalNumberField(out, level, "maxLength", schema.maxLength(), c);
    c = writeOptionalNumberField(out, level, "minItems", schema.minItems(), c);
    c = writeOptionalNumberField(out, level, "maxItems", schema.maxItems(), c);
    c = writeOptionalNumberField(out, level, "minimum", schema.minimum(), c);
    c = writeOptionalNumberField(out, level, "maximum", schema.maximum(), c);
    c = writeOptionalNumberField(out, level, "exclusiveMinimum", schema.exclusiveMinimum(), c);
    return writeOptionalStringField(out, level, "pattern", schema.pattern(), c);
  }

  private static void writeSchemaComposite(
      StringBuilder out, OpenApiSchema schema, int level, boolean needComma) {
    boolean c = needComma;
    if (schema.items() != null) {
      c = commaIfNeeded(out, c);
      indent(out, level).append("\"items\": ");
      writeSchema(out, schema.items(), level);
    }
    if (!schema.properties().isEmpty()) {
      c = commaIfNeeded(out, c);
      indent(out, level).append("\"properties\": {\n");
      int i = 0;
      for (Map.Entry<String, OpenApiSchema> prop : schema.properties().entrySet()) {
        indent(out, level + 1).append(quote(prop.getKey())).append(": ");
        writeSchema(out, prop.getValue(), level + 1);
        if (++i < schema.properties().size()) {
          out.append(',');
        }
        out.append('\n');
      }
      indent(out, level).append("}");
    }
    if (!schema.requiredProperties().isEmpty()) {
      c = commaIfNeeded(out, c);
      indent(out, level).append("\"required\": ");
      writeStringArray(out, schema.requiredProperties());
    }
    if (schema.additionalProperties() != null) {
      if (c) {
        out.append(",\n");
      }
      indent(out, level).append("\"additionalProperties\": ");
      writeSchema(out, schema.additionalProperties(), level);
    }
  }

  private static void appendOptStringField(
      StringBuilder out, int level, String name, @org.jspecify.annotations.Nullable String val) {
    if (val != null) {
      out.append(",\n");
      indent(out, level).append(quote(name)).append(": ").append(quote(val));
    }
  }

  private static boolean writeOptionalStringField(
      StringBuilder out,
      int level,
      String name,
      @org.jspecify.annotations.Nullable String val,
      boolean comma) {
    if (val == null) {
      return comma;
    }
    if (comma) {
      out.append(",\n");
    }
    indent(out, level).append(quote(name)).append(": ").append(quote(val));
    return true;
  }

  private static boolean writeOptionalNumberField(
      StringBuilder out,
      int level,
      String name,
      @org.jspecify.annotations.Nullable Number val,
      boolean comma) {
    if (val == null) {
      return comma;
    }
    if (comma) {
      out.append(",\n");
    }
    indent(out, level).append(quote(name)).append(": ").append(val);
    return true;
  }

  private static boolean commaIfNeeded(StringBuilder out, boolean needComma) {
    if (needComma) {
      out.append(",\n");
    }
    return true;
  }

  private static void writeStringArray(StringBuilder out, List<String> values) {
    out.append('[');
    for (int i = 0; i < values.size(); i++) {
      if (i > 0) {
        out.append(", ");
      }
      out.append(quote(values.get(i)));
    }
    out.append(']');
  }

  private static Map<String, List<OpenApiOperation>> groupByPath(
      List<OpenApiOperation> operations) {
    Map<String, List<OpenApiOperation>> grouped = new LinkedHashMap<>();
    for (OpenApiOperation op : operations) {
      grouped.computeIfAbsent(op.path(), ignored -> new ArrayList<>()).add(op);
    }
    return grouped;
  }

  private static StringBuilder indent(StringBuilder out, int level) {
    return out.append("  ".repeat(level));
  }

  private static String quote(String value) {
    StringBuilder sb = new StringBuilder(value.length() + 4);
    sb.append('"');
    for (int i = 0; i < value.length(); i++) {
      char ch = value.charAt(i);
      switch (ch) {
        case '"' -> sb.append("\\\"");
        case '\\' -> sb.append("\\\\");
        case '\n' -> sb.append("\\n");
        case '\r' -> sb.append("\\r");
        case '\t' -> sb.append("\\t");
        case '\b' -> sb.append("\\b");
        case '\f' -> sb.append("\\f");
        default -> {
          if (ch < 0x20) {
            sb.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
          } else {
            sb.append(ch);
          }
        }
      }
    }
    return sb.append('"').toString();
  }
}
