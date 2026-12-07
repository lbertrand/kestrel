package io.kestrel.openapi;

/** Optional interactive OpenAPI documentation UI mode (served via lightweight CDN HTML). */
public enum OpenApiUi {
  /** Do not expose an HTML UI endpoint. */
  NONE,
  /** Serve Swagger UI referencing the configured {@code /openapi.json} endpoint. */
  SWAGGER_UI,
  /** Serve Scalar API Reference referencing the configured {@code /openapi.json} endpoint. */
  SCALAR;

  String renderHtml(String title, String jsonPath) {
    String safeTitle = escapeHtml(title);
    String safeJsonPath = escapeJsAndHtmlAttr(jsonPath);
    if (this == SWAGGER_UI) {
      return """
          <!doctype html>
          <html lang="en">
          <head>
            <meta charset="utf-8"/>
            <meta name="viewport" content="width=device-width, initial-scale=1"/>
            <title>"""
          + safeTitle
          + """
          </title>
            <link rel="stylesheet" href="https://unpkg.com/swagger-ui-dist@5.18.2/swagger-ui.css" crossorigin="anonymous"/>
          </head>
          <body>
            <div id="swagger-ui"></div>
            <script src="https://unpkg.com/swagger-ui-dist@5.18.2/swagger-ui-bundle.js" crossorigin="anonymous"></script>
            <script>
              window.onload = function () {
                SwaggerUIBundle({ url: '"""
          + safeJsonPath
          + """
          ', dom_id: '#swagger-ui' });
              };
            </script>
          </body>
          </html>
          """;
    }
    if (this == SCALAR) {
      return """
          <!doctype html>
          <html lang="en">
          <head>
            <meta charset="utf-8"/>
            <meta name="viewport" content="width=device-width, initial-scale=1"/>
            <title>"""
          + safeTitle
          + """
          </title>
          </head>
          <body>
            <script id="api-reference" data-url=\""""
          + escapeHtml(jsonPath)
          + """
          "></script>
            <script src="https://cdn.jsdelivr.net/npm/@scalar/api-reference@1.25.120/dist/browser/standalone.min.js" crossorigin="anonymous"></script>
          </body>
          </html>
          """;
    }
    throw new IllegalStateException("Cannot render HTML for OpenApiUi.NONE");
  }

  private static String escapeHtml(String value) {
    return value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;");
  }

  private static String escapeJsAndHtmlAttr(String value) {
    return value
        .replace("\\", "\\\\")
        .replace("'", "\\'")
        .replace("\r", "\\r")
        .replace("\n", "\\n")
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029")
        .replace("<", "\\u003c")
        .replace(">", "\\u003e")
        .replace("\"", "\\u0022");
  }
}
