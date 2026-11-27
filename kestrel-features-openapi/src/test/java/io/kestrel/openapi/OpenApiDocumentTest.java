package io.kestrel.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.kestrel.HttpMethod;
import io.kestrel.openapi.OpenApiParameter.ParameterIn;

import org.junit.jupiter.api.Test;

class OpenApiDocumentTest {

  @Test
  void rendersDeterministicJsonAndYamlWithAllOpenApi31Features() {
    Map<String, OpenApiSchema> props = new LinkedHashMap<>();
    props.put("id", OpenApiSchema.int64().description("Unique identifier").example("42"));
    props.put("name", OpenApiSchema.string().minLength(2).maxLength(80).pattern("^[A-Za-z0-9 ]+$"));
    props.put(
        "price", OpenApiSchema.number().exclusiveMinimum(0).maximum(new BigDecimal("9999.99")));
    props.put("tags", OpenApiSchema.array(OpenApiSchema.string()).minItems(1).maxItems(5));
    props.put("metadata", OpenApiSchema.map(OpenApiSchema.string()).nullable());
    props.put("status", OpenApiSchema.enumOf(List.of("ACTIVE", "ARCHIVED")));
    props.put("note", OpenApiSchema.string().format("uuid").nullable());
    props.put("active", OpenApiSchema.bool());
    props.put("qty", OpenApiSchema.integer().minimum(1));
    props.put("parent", OpenApiSchema.ref("ParentNode").nullable());

    OpenApiSchema itemSchema =
        OpenApiSchema.object(props, List.of("id", "name")).description("Catalog item");

    OpenApiOperation getOp =
        OpenApiOperation.builder(HttpMethod.GET, "/items/{id}")
            .operationId("getItem")
            .summary("Fetch item: \"quoted\" #1")
            .description("Returns a single item\nwith multi-line text")
            .addTag("Catalog")
            .addTag("Items")
            .addParameter(
                new OpenApiParameter(
                    "id", ParameterIn.PATH, true, OpenApiSchema.int64(), "Item ID"))
            .addParameter(
                new OpenApiParameter(
                    "expand", ParameterIn.QUERY, false, OpenApiSchema.bool(), null))
            .addParameter(
                new OpenApiParameter(
                    "X-Trace", ParameterIn.HEADER, false, OpenApiSchema.string(), null))
            .addParameter(
                new OpenApiParameter(
                    "session", ParameterIn.COOKIE, false, OpenApiSchema.string(), null))
            .addSecurityScheme("bearerAuth")
            .addSecurityScheme("apiKey")
            .addResponse(
                new OpenApiResponse(
                    200, "Item found", "application/json", OpenApiSchema.ref("Item")))
            .addResponse(new OpenApiResponse(404, "Not found", null, null))
            .build();

    OpenApiOperation postOp =
        OpenApiOperation.builder(HttpMethod.POST, "/items")
            .operationId("createItem")
            .summary("Create item")
            .deprecated(true)
            .requestBody(
                new OpenApiRequestBody(
                    "application/json", OpenApiSchema.ref("Item"), true, "Item payload"))
            .addResponse(
                new OpenApiResponse(201, "Created", "application/json", OpenApiSchema.ref("Item")))
            .build();

    OpenApiDocument doc =
        OpenApiDocument.builder(
                OpenApiInfo.of("Catalog API", "1.0.0")
                    .withDescription("Sample \"Catalog\" API")
                    .withTermsOfService("https://example.com/terms"))
            .addServer(new OpenApiServer("https://api.example.com", "Production"))
            .addServer(OpenApiServer.of("http://localhost:8080"))
            .addOperation(getOp)
            .addOperation(postOp)
            .addSchema("Item", itemSchema)
            .addSchema(
                "ParentNode",
                OpenApiSchema.object(Map.of("code", OpenApiSchema.string()), List.of()))
            .addSecurityScheme("bearerAuth", OpenApiSecurityScheme.bearerJwt())
            .addSecurityScheme("apiKey", OpenApiSecurityScheme.apiKeyHeader("X-API-Key"))
            .addSecurityScheme("basic", OpenApiSecurityScheme.basicAuth())
            .build();

    String expectedJson =
        """
        {
          "openapi": "3.1.0",
          "info": {
            "title": "Catalog API",
            "version": "1.0.0",
            "description": "Sample \\"Catalog\\" API",
            "termsOfService": "https://example.com/terms"
          },
          "servers": [
            {
              "url": "https://api.example.com",
              "description": "Production"
            },
            {
              "url": "http://localhost:8080"
            }
          ],
          "paths": {
            "/items/{id}": {
              "get": {
                "operationId": "getItem",
                "summary": "Fetch item: \\"quoted\\" #1",
                "description": "Returns a single item\\nwith multi-line text",
                "tags": ["Catalog", "Items"],
                "parameters": [
                  {
                    "name": "id",
                    "in": "path",
                    "required": true,
                    "description": "Item ID",
                    "schema": {
                      "type": "integer",
                      "format": "int64"
                    }
                  },
                  {
                    "name": "expand",
                    "in": "query",
                    "required": false,
                    "schema": {
                      "type": "boolean"
                    }
                  },
                  {
                    "name": "X-Trace",
                    "in": "header",
                    "required": false,
                    "schema": {
                      "type": "string"
                    }
                  },
                  {
                    "name": "session",
                    "in": "cookie",
                    "required": false,
                    "schema": {
                      "type": "string"
                    }
                  }
                ],
                "security": [
                  { "bearerAuth": [] },
                  { "apiKey": [] }
                ],
                "responses": {
                  "200": {
                    "description": "Item found",
                    "content": {
                      "application/json": {
                        "schema": { "$ref": "#/components/schemas/Item" }
                      }
                    }
                  },
                  "404": {
                    "description": "Not found"
                  }
                }
              }
            },
            "/items": {
              "post": {
                "operationId": "createItem",
                "summary": "Create item",
                "deprecated": true,
                "requestBody": {
                  "required": true,
                  "description": "Item payload",
                  "content": {
                    "application/json": {
                      "schema": { "$ref": "#/components/schemas/Item" }
                    }
                  }
                },
                "responses": {
                  "201": {
                    "description": "Created",
                    "content": {
                      "application/json": {
                        "schema": { "$ref": "#/components/schemas/Item" }
                      }
                    }
                  }
                }
              }
            }
          },
          "components": {
            "schemas": {
              "Item": {
                "type": "object",
                "description": "Catalog item",
                "properties": {
                  "id": {
                    "type": "integer",
                    "format": "int64",
                    "description": "Unique identifier",
                    "example": "42"
                  },
                  "name": {
                    "type": "string",
                    "minLength": 2,
                    "maxLength": 80,
                    "pattern": "^[A-Za-z0-9 ]+$"
                  },
                  "price": {
                    "type": "number",
                    "maximum": 9999.99,
                    "exclusiveMinimum": 0
                  },
                  "tags": {
                    "type": "array",
                    "minItems": 1,
                    "maxItems": 5,
                    "items": {
                      "type": "string"
                    }
                  },
                  "metadata": {
                    "type": ["object", "null"],
                    "additionalProperties": {
                      "type": "string"
                    }
                  },
                  "status": {
                    "type": "string",
                    "enum": ["ACTIVE", "ARCHIVED"]
                  },
                  "note": {
                    "type": ["string", "null"],
                    "format": "uuid"
                  },
                  "active": {
                    "type": "boolean"
                  },
                  "qty": {
                    "type": "integer",
                    "format": "int32",
                    "minimum": 1
                  },
                  "parent": {
                    "oneOf": [
                      { "$ref": "#/components/schemas/ParentNode" },
                      { "type": "null" }
                    ]
                  }
                },
                "required": ["id", "name"]
              },
              "ParentNode": {
                "type": "object",
                "properties": {
                  "code": {
                    "type": "string"
                  }
                }
              }
            },
            "securitySchemes": {
              "bearerAuth": {
                "type": "http",
                "scheme": "bearer",
                "bearerFormat": "JWT"
              },
              "apiKey": {
                "type": "apiKey",
                "in": "header",
                "name": "X-API-Key"
              },
              "basic": {
                "type": "http",
                "scheme": "basic"
              }
            }
          }
        }
        """;

    assertThat(doc.toJson()).isEqualTo(expectedJson);

    String expectedYaml =
        """
        openapi: "3.1.0"
        info:
          title: Catalog API
          version: "1.0.0"
          description: "Sample \\"Catalog\\" API"
          termsOfService: "https://example.com/terms"
        servers:
          - url: "https://api.example.com"
            description: Production
          - url: "http://localhost:8080"
        paths:
          "/items/{id}":
            get:
              operationId: getItem
              summary: "Fetch item: \\"quoted\\" #1"
              description: "Returns a single item\\nwith multi-line text"
              tags:
                - Catalog
                - Items
              parameters:
                - name: id
                  in: path
                  required: true
                  description: Item ID
                  schema:
                    type: integer
                    format: int64
                - name: expand
                  in: query
                  required: false
                  schema:
                    type: boolean
                - name: "X-Trace"
                  in: header
                  required: false
                  schema:
                    type: string
                - name: session
                  in: cookie
                  required: false
                  schema:
                    type: string
              security:
                - bearerAuth: []
                - apiKey: []
              responses:
                "200":
                  description: Item found
                  content:
                    application/json:
                      schema:
                        $ref: "#/components/schemas/Item"
                "404":
                  description: Not found
          /items:
            post:
              operationId: createItem
              summary: Create item
              deprecated: true
              requestBody:
                required: true
                description: Item payload
                content:
                  application/json:
                    schema:
                      $ref: "#/components/schemas/Item"
              responses:
                "201":
                  description: Created
                  content:
                    application/json:
                      schema:
                        $ref: "#/components/schemas/Item"
        components:
          schemas:
            Item:
              type: object
              description: Catalog item
              properties:
                id:
                  type: integer
                  format: int64
                  description: Unique identifier
                  example: "42"
                name:
                  type: string
                  minLength: 2
                  maxLength: 80
                  pattern: "^[A-Za-z0-9 ]+$"
                price:
                  type: number
                  maximum: 9999.99
                  exclusiveMinimum: 0
                tags:
                  type: array
                  minItems: 1
                  maxItems: 5
                  items:
                    type: string
                metadata:
                  type:
                    - object
                    - "null"
                  additionalProperties:
                    type: string
                status:
                  type: string
                  enum:
                    - ACTIVE
                    - ARCHIVED
                note:
                  type:
                    - string
                    - "null"
                  format: uuid
                active:
                  type: boolean
                qty:
                  type: integer
                  format: int32
                  minimum: 1
                parent:
                  oneOf:
                    - $ref: "#/components/schemas/ParentNode"
                    - type: "null"
              required:
                - id
                - name
            ParentNode:
              type: object
              properties:
                code:
                  type: string
          securitySchemes:
            bearerAuth:
              type: http
              scheme: bearer
              bearerFormat: JWT
            apiKey:
              type: apiKey
              in: header
              name: "X-API-Key"
            basic:
              type: http
              scheme: basic
        """;

    assertThat(doc.toYaml()).isEqualTo(expectedYaml);
  }

  @Test
  void rendersEmptyPathsWithoutComponentsWhenMinimal() {
    OpenApiDocument doc = OpenApiDocument.builder("Minimal", "0.1.0").build();
    assertThat(doc.toJson())
        .isEqualTo(
            """
            {
              "openapi": "3.1.0",
              "info": {
                "title": "Minimal",
                "version": "0.1.0"
              },
              "paths": {}
            }
            """);
    assertThat(doc.toYaml())
        .isEqualTo(
            """
            openapi: "3.1.0"
            info:
              title: Minimal
              version: "0.1.0"
            paths: {}
            """);

    OpenApiOperation defaultRespOp = OpenApiOperation.builder(HttpMethod.GET, "/ping").build();
    OpenApiDocument singleOpDoc =
        OpenApiDocument.builder("Ping", "1.0.0").addOperation(defaultRespOp).build();
    assertThat(singleOpDoc.toJson()).contains("\"200\"").contains("\"description\": \"OK\"");
    assertThat(singleOpDoc.toYaml()).contains("\"200\":").contains("description: OK");
  }

  @Test
  void escapesControlCharsAndYamlKeywordsAndExposesAccessors() {
    OpenApiDocument doc =
        OpenApiDocument.builder("Control", "true")
            .info(OpenApiInfo.of("Control", "null").withDescription("a\tb\rc\bd\fe\u0007z"))
            .addSchema("Flag", OpenApiSchema.enumOf(List.of("true", "false", "null", "~", "-1")))
            .addSecurityScheme("bearerAuth", OpenApiSecurityScheme.bearerJwt())
            .build();

    assertThat(doc.info().title()).isEqualTo("Control");
    assertThat(doc.servers()).isEmpty();
    assertThat(doc.operations()).isEmpty();
    assertThat(doc.schemas()).containsKey("Flag");
    assertThat(doc.securitySchemes()).containsKey("bearerAuth");
    assertThat(java.util.Objects.requireNonNull(doc.schemas().get("Flag")).enumValues())
        .containsExactly("true", "false", "null", "~", "-1");

    assertThat(doc.toJson()).contains("a\\tb\\rc\\bd\\fe\\u0007z");
    assertThat(doc.toYaml())
        .contains("version: \"null\"")
        .contains("- \"true\"")
        .contains("- \"false\"")
        .contains("- \"null\"")
        .contains("- \"~\"")
        .contains("- \"-1\"");

    assertThatThrownBy(() -> OpenApiUi.NONE.renderHtml("API", "/openapi.json"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void validatesModelInvariants() {
    assertThatThrownBy(() -> OpenApiInfo.of(" ", "1.0"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiInfo.of("API", ""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiServer.of(" ")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiSchema.ref(" ")).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiSchema.enumOf(List.of()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiSchema.string().minLength(-1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiSchema.string().maxLength(-1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiSchema.array(OpenApiSchema.string()).minItems(-1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiSchema.array(OpenApiSchema.string()).maxItems(-1))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiSchema.string().format(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiSchema.string().description(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiSchema.string().example(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiSchema.string().pattern(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> new OpenApiParameter("", ParameterIn.QUERY, false, OpenApiSchema.string(), null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new OpenApiRequestBody(" ", OpenApiSchema.string(), true, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new OpenApiResponse(99, "Bad", null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new OpenApiResponse(200, " ", null, null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiSecurityScheme.apiKeyHeader(" "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> OpenApiOperation.builder(HttpMethod.GET, "no-leading-slash"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () -> OpenApiDocument.builder("A", "1").addSchema(" ", OpenApiSchema.string()))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                OpenApiDocument.builder("A", "1")
                    .addSecurityScheme(" ", OpenApiSecurityScheme.basicAuth()))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
