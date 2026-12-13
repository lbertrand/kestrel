package io.kestrel.staticfiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import io.kestrel.helidon.HelidonServerFeature;

import io.helidon.common.Weighted;
import io.helidon.http.HeaderName;
import io.helidon.http.HeaderNames;
import io.helidon.webserver.WebServer;
import io.helidon.webserver.WebServerConfig;
import io.helidon.webserver.spi.ServerFeature;
import io.helidon.webserver.staticcontent.ClasspathHandlerConfig;
import io.helidon.webserver.staticcontent.StaticContentFeature;

/** Provides static file serving capabilities for Kestrel applications. */
public record StaticFiles(List<StaticMapping> mappings) implements HelidonServerFeature {

  /** Validates and defensively copies the static mappings list. */
  public StaticFiles {
    mappings = List.copyOf(Objects.requireNonNull(mappings, "mappings must not be null"));
  }

  /** Represents a mapping between a classpath location and a web context. */
  public record StaticMapping(String location, String context) {

    /** Validates non-null, traversal-free location and context. */
    public StaticMapping {
      validateSafePath(location, "location", false);
      validateSafePath(context, "context", true);
    }
  }

  /**
   * Creates a feature that serves static files from a classpath directory.
   *
   * @param classpathPath The path on the classpath to serve files from (e.g., "static").
   * @return A new {@link StaticFiles} feature.
   */
  public static StaticFiles fromClasspath(String classpathPath) {
    return new StaticFiles(List.of(new StaticMapping(classpathPath, "/")));
  }

  /**
   * Configures the web context path for the last added mapping.
   *
   * @param webContext The web prefix (e.g., "/static").
   * @return A new {@link StaticFiles} feature with the updated context for the last mapping.
   */
  public StaticFiles at(String webContext) {
    if (mappings.isEmpty()) {
      return this;
    }
    Objects.requireNonNull(webContext, "webContext must not be null");
    String normalized =
        webContext.length() > 1 && webContext.endsWith("/")
            ? webContext.substring(0, webContext.length() - 1)
            : webContext;
    List<StaticMapping> newMappings = new ArrayList<>(mappings);
    StaticMapping last = newMappings.remove(newMappings.size() - 1);
    newMappings.add(new StaticMapping(last.location(), normalized));
    return new StaticFiles(List.copyOf(newMappings));
  }

  /**
   * Adds another classpath location to be served.
   *
   * @param classpathPath The classpath path.
   * @return A new {@link StaticFiles} feature with the added mapping.
   */
  public StaticFiles and(String classpathPath) {
    List<StaticMapping> newMappings = new ArrayList<>(mappings);
    newMappings.add(new StaticMapping(classpathPath, "/"));
    return new StaticFiles(List.copyOf(newMappings));
  }

  @Override
  public void configureServer(WebServerConfig.Builder builder) {
    builder.addFeature(helidonFeature());
    if (!mappings.isEmpty()) {
      builder.addFeature(new StaticSecurityHeadersFeature(mappings));
    }
  }

  @Override
  public ServerFeature helidonFeature() {
    var builder = StaticContentFeature.builder();
    for (StaticMapping mapping : mappings) {
      builder.addClasspath(
          ClasspathHandlerConfig.builder()
              .location(mapping.location())
              .context(mapping.context())
              .build());
    }
    return builder.build();
  }

  private static void validateSafePath(
      String value, String fieldName, boolean requireLeadingSlash) {
    Objects.requireNonNull(value, fieldName + " must not be null");
    if (value.isBlank()) {
      throw new IllegalArgumentException(fieldName + " must not be blank");
    }
    if (requireLeadingSlash && !value.startsWith("/")) {
      throw new IllegalArgumentException(fieldName + " must start with '/'");
    }
    if (value.indexOf('\\') >= 0 || value.contains("//")) {
      throw new IllegalArgumentException(fieldName + " contains forbidden path characters");
    }
    rejectControlChars(value, fieldName);
    rejectDotSegments(value, fieldName);
  }

  private static void rejectControlChars(String value, String fieldName) {
    for (int i = 0; i < value.length(); i++) {
      char c = value.charAt(i);
      if (c < 0x20 || c == 0x7F) {
        throw new IllegalArgumentException(fieldName + " contains control characters");
      }
    }
  }

  private static void rejectDotSegments(String value, String fieldName) {
    int start = 0;
    int len = value.length();
    while (start <= len) {
      int slash = value.indexOf('/', start);
      int end = slash < 0 ? len : slash;
      String segment = value.substring(start, end);
      if (".".equals(segment) || "..".equals(segment)) {
        throw new IllegalArgumentException(fieldName + " must not contain '.' or '..' segments");
      }
      if (slash < 0) {
        break;
      }
      start = slash + 1;
    }
  }

  static final class StaticSecurityHeadersFeature implements ServerFeature, Weighted {

    private static final HeaderName X_CONTENT_TYPE_OPTIONS =
        HeaderNames.create("X-Content-Type-Options");

    private final List<String> contextPrefixes;

    StaticSecurityHeadersFeature(List<StaticMapping> mappings) {
      List<String> prefixes = new ArrayList<>(mappings.size());
      for (StaticMapping mapping : mappings) {
        prefixes.add(mapping.context());
      }
      this.contextPrefixes = List.copyOf(prefixes);
    }

    @Override
    public double weight() {
      return 1000.0;
    }

    @Override
    public String name() {
      return "kestrel-static-security-headers";
    }

    @Override
    public String type() {
      return "kestrel-static-security-headers";
    }

    @Override
    public void setup(ServerFeatureContext context) {
      context
          .socket(WebServer.DEFAULT_SOCKET_NAME)
          .httpRouting()
          .addFilter(
              (chain, req, res) -> {
                String path = req.path().path();
                if (matchesAnyPrefix(path) && !res.headers().contains(X_CONTENT_TYPE_OPTIONS)) {
                  res.header(X_CONTENT_TYPE_OPTIONS, "nosniff");
                }
                chain.proceed();
              });
    }

    private boolean matchesAnyPrefix(String path) {
      for (String prefix : contextPrefixes) {
        String normalized =
            prefix.length() > 1 && prefix.endsWith("/")
                ? prefix.substring(0, prefix.length() - 1)
                : prefix;
        if ("/".equals(normalized)
            || path.equals(normalized)
            || path.startsWith(normalized + "/")) {
          return true;
        }
      }
      return false;
    }
  }
}
