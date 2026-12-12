package io.kestrel.helidon;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import io.kestrel.http.HttpHeaderNames;

import io.helidon.http.HeaderName;
import io.helidon.http.HeaderNames;

/**
 * Package-private lookup table mapping standard {@link HttpHeaderNames} (case-insensitively) to
 * pre-allocated Helidon {@link HeaderName} instances.
 */
final class HelidonHeaders {

  private static final Map<String, HeaderName> BY_LOWER_NAME = buildTable();

  private HelidonHeaders() {}

  static HeaderName resolve(String name) {
    HeaderName cached = BY_LOWER_NAME.get(name);
    if (cached != null) {
      return cached;
    }
    cached = BY_LOWER_NAME.get(name.toLowerCase(Locale.ROOT));
    return cached != null ? cached : HeaderNames.create(name);
  }

  private static Map<String, HeaderName> buildTable() {
    Map<String, HeaderName> map = new HashMap<>(128);
    registerStandardHeaders(map);
    registerExtendedHeaders(map);
    return Map.copyOf(map);
  }

  private static void registerStandardHeaders(Map<String, HeaderName> map) {
    register(map, HttpHeaderNames.ACCEPT, HeaderNames.ACCEPT);
    register(map, HttpHeaderNames.ACCEPT_CHARSET, HeaderNames.ACCEPT_CHARSET);
    register(map, HttpHeaderNames.ACCEPT_ENCODING, HeaderNames.ACCEPT_ENCODING);
    register(map, HttpHeaderNames.ACCEPT_LANGUAGE, HeaderNames.ACCEPT_LANGUAGE);
    register(map, HttpHeaderNames.ACCEPT_RANGES, HeaderNames.ACCEPT_RANGES);
    register(map, HttpHeaderNames.ACCEPT_PATCH, HeaderNames.ACCEPT_PATCH);
    register(map, HttpHeaderNames.AUTHORIZATION, HeaderNames.AUTHORIZATION);
    register(map, HttpHeaderNames.PROXY_AUTHENTICATE, HeaderNames.PROXY_AUTHENTICATE);
    register(map, HttpHeaderNames.PROXY_AUTHORIZATION, HeaderNames.PROXY_AUTHORIZATION);
    register(map, HttpHeaderNames.WWW_AUTHENTICATE, HeaderNames.WWW_AUTHENTICATE);
    register(map, HttpHeaderNames.CACHE_CONTROL, HeaderNames.CACHE_CONTROL);
    register(map, HttpHeaderNames.PRAGMA, HeaderNames.PRAGMA);
    register(map, HttpHeaderNames.EXPIRES, HeaderNames.EXPIRES);
    register(map, HttpHeaderNames.ETAG, HeaderNames.ETAG);
    register(map, HttpHeaderNames.IF_MATCH, HeaderNames.IF_MATCH);
    register(map, HttpHeaderNames.IF_NONE_MATCH, HeaderNames.IF_NONE_MATCH);
    register(map, HttpHeaderNames.IF_MODIFIED_SINCE, HeaderNames.IF_MODIFIED_SINCE);
    register(map, HttpHeaderNames.IF_UNMODIFIED_SINCE, HeaderNames.IF_UNMODIFIED_SINCE);
    register(map, HttpHeaderNames.LAST_MODIFIED, HeaderNames.LAST_MODIFIED);
    register(map, HttpHeaderNames.AGE, HeaderNames.AGE);
    register(map, HttpHeaderNames.VARY, HeaderNames.VARY);
    register(map, HttpHeaderNames.CONNECTION, HeaderNames.CONNECTION);
    register(map, HttpHeaderNames.KEEP_ALIVE);
    register(map, HttpHeaderNames.HOST, HeaderNames.HOST);
    register(map, HttpHeaderNames.UPGRADE, HeaderNames.UPGRADE);
    register(map, HttpHeaderNames.CONTENT_TYPE, HeaderNames.CONTENT_TYPE);
    register(map, HttpHeaderNames.CONTENT_LENGTH, HeaderNames.CONTENT_LENGTH);
    register(map, HttpHeaderNames.CONTENT_ENCODING, HeaderNames.CONTENT_ENCODING);
    register(map, HttpHeaderNames.CONTENT_LANGUAGE, HeaderNames.CONTENT_LANGUAGE);
    register(map, HttpHeaderNames.CONTENT_LOCATION, HeaderNames.CONTENT_LOCATION);
    register(map, HttpHeaderNames.CONTENT_DISPOSITION, HeaderNames.CONTENT_DISPOSITION);
    register(map, HttpHeaderNames.CONTENT_RANGE, HeaderNames.CONTENT_RANGE);
    register(map, HttpHeaderNames.COOKIE, HeaderNames.COOKIE);
    register(map, HttpHeaderNames.SET_COOKIE, HeaderNames.SET_COOKIE);
    register(map, HttpHeaderNames.USER_AGENT, HeaderNames.USER_AGENT);
    register(map, HttpHeaderNames.REFERER, HeaderNames.REFERER);
    register(map, HttpHeaderNames.ORIGIN, HeaderNames.ORIGIN);
    register(map, HttpHeaderNames.FORWARDED, HeaderNames.FORWARDED);
  }

  private static void registerExtendedHeaders(Map<String, HeaderName> map) {
    register(map, HttpHeaderNames.X_FORWARDED_FOR, HeaderNames.X_FORWARDED_FOR);
    register(map, HttpHeaderNames.X_FORWARDED_HOST, HeaderNames.X_FORWARDED_HOST);
    register(map, HttpHeaderNames.X_FORWARDED_PROTO, HeaderNames.X_FORWARDED_PROTO);
    register(map, HttpHeaderNames.X_FORWARDED_PORT, HeaderNames.X_FORWARDED_PORT);
    register(map, HttpHeaderNames.X_FORWARDED_PREFIX, HeaderNames.X_FORWARDED_PREFIX);
    register(map, HttpHeaderNames.LOCATION, HeaderNames.LOCATION);
    register(map, HttpHeaderNames.SERVER, HeaderNames.SERVER);
    register(map, HttpHeaderNames.DATE, HeaderNames.DATE);
    register(map, HttpHeaderNames.ALLOW, HeaderNames.ALLOW);
    register(map, HttpHeaderNames.RETRY_AFTER, HeaderNames.RETRY_AFTER);
    register(map, HttpHeaderNames.LINK, HeaderNames.LINK);
    register(map, HttpHeaderNames.STRICT_TRANSPORT_SECURITY, HeaderNames.STRICT_TRANSPORT_SECURITY);
    register(map, HttpHeaderNames.X_CONTENT_TYPE_OPTIONS, HeaderNames.X_CONTENT_TYPE_OPTIONS);
    register(map, HttpHeaderNames.X_FRAME_OPTIONS);
    register(map, HttpHeaderNames.X_XSS_PROTECTION);
    register(map, HttpHeaderNames.ACCESS_CONTROL_ALLOW_ORIGIN);
    register(map, HttpHeaderNames.ACCESS_CONTROL_ALLOW_METHODS);
    register(map, HttpHeaderNames.ACCESS_CONTROL_ALLOW_HEADERS);
    register(map, HttpHeaderNames.ACCESS_CONTROL_ALLOW_CREDENTIALS);
    register(map, HttpHeaderNames.ACCESS_CONTROL_EXPOSE_HEADERS);
    register(map, HttpHeaderNames.ACCESS_CONTROL_MAX_AGE);
    register(map, HttpHeaderNames.ACCESS_CONTROL_REQUEST_METHOD);
    register(map, HttpHeaderNames.ACCESS_CONTROL_REQUEST_HEADERS);
    register(map, HttpHeaderNames.TRACEPARENT);
    register(map, HttpHeaderNames.X_TRACE_ID);
    register(map, "X-RateLimit-Limit");
    register(map, "X-RateLimit-Remaining");
    register(map, "Idempotency-Key");
    register(map, "Idempotency-Replayed");
    register(map, HttpHeaderNames.RANGE, HeaderNames.RANGE);
    register(map, HttpHeaderNames.TE, HeaderNames.TE);
    register(map, HttpHeaderNames.TRAILER, HeaderNames.TRAILER);
    register(map, HttpHeaderNames.TRANSFER_ENCODING, HeaderNames.TRANSFER_ENCODING);
    register(map, HttpHeaderNames.VIA, HeaderNames.VIA);
    register(map, HttpHeaderNames.WARNING, HeaderNames.WARNING);
  }

  private static void register(Map<String, HeaderName> map, String rawName) {
    register(map, rawName, HeaderNames.create(rawName));
  }

  private static void register(Map<String, HeaderName> map, String rawName, HeaderName headerName) {
    map.put(rawName, headerName);
    map.put(rawName.toLowerCase(Locale.ROOT), headerName);
  }
}
