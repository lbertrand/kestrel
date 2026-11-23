package io.kestrel;

/**
 * Provides constants for common MIME types (Media Types).
 *
 * <p>These constants represent standard IANA media types and mirror the coverage provided by the
 * underlying Helidon engine constants.
 */
public final class MimeTypes {
  private MimeTypes() {} // Prevent instantiation

  // Text
  public static final String TEXT_PLAIN = "text/plain";
  public static final String TEXT_HTML = "text/html";
  public static final String TEXT_CSS = "text/css";
  public static final String TEXT_XML = "text/xml";
  public static final String TEXT_JAVASCRIPT = "text/javascript";
  public static final String TEXT_MARKDOWN = "text/markdown";
  public static final String TEXT_CSV = "text/csv";
  public static final String TEXT_EVENT_STREAM = "text/event-stream";
  public static final String TEXT_YAML = "text/yaml";

  // Application
  public static final String APPLICATION_JSON = "application/json";
  public static final String APPLICATION_PROBLEM_JSON = "application/problem+json";
  public static final String APPLICATION_XML = "application/xml";
  public static final String APPLICATION_YAML = "application/yaml";
  public static final String APPLICATION_JAVASCRIPT = "application/javascript";
  public static final String APPLICATION_OCTET_STREAM = "application/octet-stream";
  public static final String APPLICATION_FORM_URLENCODED = "application/x-www-form-urlencoded";
  public static final String APPLICATION_PDF = "application/pdf";
  public static final String APPLICATION_ZIP = "application/zip";
  public static final String APPLICATION_GZIP = "application/gzip";
  public static final String APPLICATION_GRAPHQL = "application/graphql+json";
  public static final String APPLICATION_WASM = "application/wasm";
  public static final String APPLICATION_ATOM_XML = "application/atom+xml";
  public static final String APPLICATION_XHTML_XML = "application/xhtml+xml";
  public static final String APPLICATION_SVG_XML = "application/svg+xml";
  public static final String APPLICATION_OPENAPI_YAML =
      "application/vnd.oai.openapi"; // standardized
  public static final String APPLICATION_OPENAPI_JSON = "application/vnd.oai.openapi+json";

  // Image
  public static final String IMAGE_PNG = "image/png";
  public static final String IMAGE_JPEG = "image/jpeg";
  public static final String IMAGE_GIF = "image/gif";
  public static final String IMAGE_WEBP = "image/webp";
  public static final String IMAGE_SVG_XML = "image/svg+xml"; // Alias for common usage
  public static final String IMAGE_ICON = "image/x-icon";

  // Multipart
  public static final String MULTIPART_FORM_DATA = "multipart/form-data";
  public static final String MULTIPART_BYTERANGES = "multipart/byteranges";

  // Font
  public static final String FONT_WOFF = "font/woff";
  public static final String FONT_WOFF2 = "font/woff2";
  public static final String FONT_TTF = "font/ttf";
  public static final String FONT_OTF = "font/otf";
}
