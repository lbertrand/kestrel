package io.kestrel.perf.simulations;

import static io.gatling.javaapi.http.HttpDsl.http;

import io.gatling.javaapi.http.HttpProtocolBuilder;

/** Shared Gatling HTTP protocol configuration with HTTP/1.1 keep-alive connection sharing. */
final class KestrelHttpProtocol {

  private static final String BASE_URL =
      System.getProperty("gatling.baseUrl", "http://127.0.0.1:8080");
  private static final boolean SHARE_CONNECTIONS =
      Boolean.parseBoolean(System.getProperty("gatling.shareConnections", "true"));

  private KestrelHttpProtocol() {}

  static HttpProtocolBuilder forAccept(String acceptHeader) {
    HttpProtocolBuilder builder =
        http.baseUrl(BASE_URL)
            .wsBaseUrl(BASE_URL.replaceFirst("^http", "ws"))
            .acceptHeader(acceptHeader)
            .doNotTrackHeader("1")
            .acceptLanguageHeader("en-US,en;q=0.5")
            .acceptEncodingHeader("gzip, deflate")
            .userAgentHeader("Gatling/KestrelPerformanceTest");
    return SHARE_CONNECTIONS ? builder.shareConnections() : builder;
  }
}
