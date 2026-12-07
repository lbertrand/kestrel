package io.kestrel.openapi;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Pure, deterministic, zero-reflection OpenAPI 3.1 YAML renderer. */
final class OpenApiYamlRenderer {

  private static final Set<String> RESERVED_KEYWORDS =
      Set.of(
          "y", "n", "yes", "no", "on", "off", "true", "false", "null", "~", ".nan", ".inf", "+.inf",
          "-.inf");

  private OpenApiYamlRenderer() {}

  static String render(OpenApiDocument document) {
    StringBuilder out = new StringBuilder(1024);
    out.append("openapi: ").append(scalar(OpenApiDocument.OPENAPI_VERSION)).append('\n');
    writeInfo(out, document.info());
    writeServers(out, document.servers());
    writePaths(out, document.operations());
    writeComponents(out, document.schemas(), document.securitySchemes());
    return out.toString();
  }

  private static void writeInfo(StringBuilder out, OpenApiInfo info) {
    out.append("info:\n");
    indent(out, 1).append("title: ").append(scalar(info.title())).append('\n');
    indent(out, 1).append("version: ").append(scalar(info.version())).append('\n');
    if (info.description() != null) {
      indent(out, 1).append("description: ").append(scalar(info.description())).append('\n');
    }
    if (info.termsOfService() != null) {
      indent(out, 1).append("termsOfService: ").append(scalar(info.termsOfService())).append('\n');
    }
  }

  private static void writeServers(StringBuilder out, List<OpenApiServer> servers) {
    if (servers.isEmpty()) {
      return;
    }
    out.append("servers:\n");
    for (OpenApiServer server : servers) {
      indent(out, 1).append("- url: ").append(scalar(server.url())).append('\n');
      if (server.description() != null) {
        indent(out, 2).append("description: ").append(scalar(server.description())).append('\n');
      }
    }
  }

  private static void writePaths(StringBuilder out, List<OpenApiOperation> operations) {
    if (operations.isEmpty()) {
      out.append("paths: {}\n");
      return;
    }
    out.append("paths:\n");
    Map<String, List<OpenApiOperation>> byPath = groupByPath(operations);
    for (Map.Entry<String, List<OpenApiOperation>> entry : byPath.entrySet()) {
      indent(out, 1).append(scalar(entry.getKey())).append(":\n");
      for (OpenApiOperation op : entry.getValue()) {
        indent(out, 2).append(op.method().name().toLowerCase(Locale.ROOT)).append(":\n");
        writeOperation(out, op);
      }
    }
  }

  private static void writeOperation(StringBuilder out, OpenApiOperation op) {
    writeOptScalar(out, 3, "operationId", op.operationId());
    writeOptScalar(out, 3, "summary", op.summary());
    writeOptScalar(out, 3, "description", op.description());
    if (!op.tags().isEmpty()) {
      indent(out, 3).append("tags:\n");
      for (String tag : op.tags()) {
        indent(out, 4).append("- ").append(scalar(tag)).append('\n');
      }
    }
    if (op.deprecated()) {
      indent(out, 3).append("deprecated: true\n");
    }
    if (!op.parameters().isEmpty()) {
      writeParameters(out, op.parameters());
    }
    if (op.requestBody() != null) {
      writeRequestBody(out, op.requestBody());
    }
    if (!op.securitySchemes().isEmpty()) {
      indent(out, 3).append("security:\n");
      for (String scheme : op.securitySchemes()) {
        indent(out, 4).append("- ").append(scalar(scheme)).append(": []\n");
      }
    }
    writeResponses(out, op.responses());
  }

  private static void writeParameters(StringBuilder out, List<OpenApiParameter> params) {
    indent(out, 3).append("parameters:\n");
    for (OpenApiParameter p : params) {
      indent(out, 4).append("- name: ").append(scalar(p.name())).append('\n');
      indent(out, 5).append("in: ").append(p.in().wireName()).append('\n');
      indent(out, 5).append("required: ").append(p.required()).append('\n');
      writeOptScalar(out, 5, "description", p.description());
      indent(out, 5).append("schema:\n");
      writeSchema(out, p.schema(), 6);
    }
  }

  private static void writeRequestBody(StringBuilder out, OpenApiRequestBody body) {
    indent(out, 3).append("requestBody:\n");
    indent(out, 4).append("required: ").append(body.required()).append('\n');
    writeOptScalar(out, 4, "description", body.description());
    indent(out, 4).append("content:\n");
    indent(out, 5).append(scalar(body.contentType())).append(":\n");
    indent(out, 6).append("schema:\n");
    writeSchema(out, body.schema(), 7);
  }

  private static void writeResponses(StringBuilder out, List<OpenApiResponse> responses) {
    indent(out, 3).append("responses:\n");
    List<OpenApiResponse> effective =
        responses.isEmpty() ? List.of(new OpenApiResponse(200, "OK", null, null)) : responses;
    for (OpenApiResponse r : effective) {
      indent(out, 4).append(quotedKey(Integer.toString(r.statusCode()))).append(":\n");
      indent(out, 5).append("description: ").append(scalar(r.description())).append('\n');
      if (r.contentType() != null && r.schema() != null) {
        indent(out, 5).append("content:\n");
        indent(out, 6).append(scalar(r.contentType())).append(":\n");
        indent(out, 7).append("schema:\n");
        writeSchema(out, r.schema(), 8);
      }
    }
  }

  private static void writeComponents(
      StringBuilder out,
      Map<String, OpenApiSchema> schemas,
      Map<String, OpenApiSecurityScheme> securitySchemes) {
    if (schemas.isEmpty() && securitySchemes.isEmpty()) {
      return;
    }
    out.append("components:\n");
    if (!schemas.isEmpty()) {
      indent(out, 1).append("schemas:\n");
      for (Map.Entry<String, OpenApiSchema> entry : schemas.entrySet()) {
        indent(out, 2).append(scalar(entry.getKey())).append(":\n");
        writeSchema(out, entry.getValue(), 3);
      }
    }
    if (!securitySchemes.isEmpty()) {
      indent(out, 1).append("securitySchemes:\n");
      for (Map.Entry<String, OpenApiSecurityScheme> entry : securitySchemes.entrySet()) {
        OpenApiSecurityScheme s = entry.getValue();
        indent(out, 2).append(scalar(entry.getKey())).append(":\n");
        indent(out, 3).append("type: ").append(scalar(s.type())).append('\n');
        writeOptScalar(out, 3, "scheme", s.scheme());
        writeOptScalar(out, 3, "bearerFormat", s.bearerFormat());
        writeOptScalar(out, 3, "in", s.in());
        writeOptScalar(out, 3, "name", s.parameterName());
        writeOptScalar(out, 3, "description", s.description());
      }
    }
  }

  private static void writeSchema(StringBuilder out, OpenApiSchema schema, int level) {
    if (schema.ref() != null) {
      writeRefSchema(out, schema, level);
      return;
    }
    if (schema.type() != null) {
      if (schema.isNullable()) {
        indent(out, level).append("type:\n");
        indent(out, level + 1).append("- ").append(scalar(schema.type())).append('\n');
        indent(out, level + 1).append("- \"null\"\n");
      } else {
        indent(out, level).append("type: ").append(scalar(schema.type())).append('\n');
      }
    }
    writeOptScalar(out, level, "format", schema.format());
    writeOptScalar(out, level, "description", schema.description());
    writeOptScalar(out, level, "example", schema.example());
    writeSchemaConstraintsAndMembers(out, schema, level);
  }

  private static void writeRefSchema(StringBuilder out, OpenApiSchema schema, int level) {
    String refTarget = schema.ref();
    if (refTarget == null) {
      return;
    }
    if (!schema.isNullable()) {
      indent(out, level).append("$ref: ").append(scalar(refTarget)).append('\n');
      writeOptScalar(out, level, "description", schema.description());
      writeOptScalar(out, level, "example", schema.example());
      return;
    }
    indent(out, level).append("oneOf:\n");
    indent(out, level + 1).append("- $ref: ").append(scalar(refTarget)).append('\n');
    indent(out, level + 1).append("- type: \"null\"\n");
    writeOptScalar(out, level, "description", schema.description());
    writeOptScalar(out, level, "example", schema.example());
  }

  private static void writeSchemaConstraintsAndMembers(
      StringBuilder out, OpenApiSchema schema, int level) {
    if (!schema.enumValues().isEmpty()) {
      indent(out, level).append("enum:\n");
      for (String value : schema.enumValues()) {
        indent(out, level + 1).append("- ").append(scalar(value)).append('\n');
      }
    }
    writeOptNumber(out, level, "minLength", schema.minLength());
    writeOptNumber(out, level, "maxLength", schema.maxLength());
    writeOptNumber(out, level, "minItems", schema.minItems());
    writeOptNumber(out, level, "maxItems", schema.maxItems());
    writeOptNumber(out, level, "minimum", schema.minimum());
    writeOptNumber(out, level, "maximum", schema.maximum());
    writeOptNumber(out, level, "exclusiveMinimum", schema.exclusiveMinimum());
    writeOptScalar(out, level, "pattern", schema.pattern());
    if (schema.items() != null) {
      indent(out, level).append("items:\n");
      writeSchema(out, schema.items(), level + 1);
    }
    writeSchemaObjectProperties(out, schema, level);
  }

  private static void writeSchemaObjectProperties(
      StringBuilder out, OpenApiSchema schema, int level) {
    if (!schema.properties().isEmpty()) {
      indent(out, level).append("properties:\n");
      for (Map.Entry<String, OpenApiSchema> prop : schema.properties().entrySet()) {
        indent(out, level + 1).append(scalar(prop.getKey())).append(":\n");
        writeSchema(out, prop.getValue(), level + 2);
      }
    }
    if (!schema.requiredProperties().isEmpty()) {
      indent(out, level).append("required:\n");
      for (String req : schema.requiredProperties()) {
        indent(out, level + 1).append("- ").append(scalar(req)).append('\n');
      }
    }
    if (schema.additionalProperties() != null) {
      indent(out, level).append("additionalProperties:\n");
      writeSchema(out, schema.additionalProperties(), level + 1);
    }
  }

  private static void writeOptScalar(
      StringBuilder out, int level, String key, @org.jspecify.annotations.Nullable String value) {
    if (value != null) {
      indent(out, level).append(key).append(": ").append(scalar(value)).append('\n');
    }
  }

  private static void writeOptNumber(
      StringBuilder out, int level, String key, @org.jspecify.annotations.Nullable Number value) {
    if (value != null) {
      indent(out, level).append(key).append(": ").append(value).append('\n');
    }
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

  private static String quotedKey(String value) {
    return '"' + value + '"';
  }

  private static String scalar(String value) {
    if (isPlainSafe(value)) {
      return value;
    }
    StringBuilder quoted = new StringBuilder(value.length() + 8);
    quoted.append('"');
    for (int i = 0; i < value.length(); i++) {
      appendEscapedChar(quoted, value.charAt(i));
    }
    quoted.append('"');
    return quoted.toString();
  }

  private static void appendEscapedChar(StringBuilder out, char c) {
    switch (c) {
      case '\\' -> out.append("\\\\");
      case '"' -> out.append("\\\"");
      case '\b' -> out.append("\\b");
      case '\f' -> out.append("\\f");
      case '\n' -> out.append("\\n");
      case '\r' -> out.append("\\r");
      case '\t' -> out.append("\\t");
      default -> {
        if (c < 0x20 || c == 0x7F) {
          out.append("\\u00");
          out.append(Character.forDigit((c >> 4) & 0xF, 16));
          out.append(Character.forDigit(c & 0xF, 16));
        } else {
          out.append(c);
        }
      }
    }
  }

  private static boolean isPlainSafe(String value) {
    if (value.isEmpty() || !value.trim().equals(value) || isReservedKeywordOrNumeric(value)) {
      return false;
    }
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c < 0x20 || c == 0x7F || ":{}[],&*#?|-<>=!%@`\"'\\".indexOf(c) >= 0) {
        return false;
      }
    }
    return true;
  }

  private static boolean isReservedKeywordOrNumeric(String value) {
    char first = value.charAt(0);
    if (Character.isDigit(first) || first == '-' || first == '+' || first == '.') {
      return true;
    }
    return RESERVED_KEYWORDS.contains(value.toLowerCase(Locale.ROOT));
  }
}
