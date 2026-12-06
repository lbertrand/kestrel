package io.kestrel.http;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import io.kestrel.MimeTypes;
import io.kestrel.exception.PayloadTooLargeException;

import org.jspecify.annotations.Nullable;

/** Bounded, zero-reflection RFC 7578 {@code multipart/form-data} parser. */
final class MultipartParser {

  private static final int BUFFER_SIZE = 8192;

  private MultipartParser() {}

  static MultipartForm parse(
      @Nullable String contentTypeHeader,
      InputStream inputStream,
      long maxTotalBytes,
      int maxParts) {
    Objects.requireNonNull(inputStream, "inputStream must not be null");
    if (maxTotalBytes < 1) {
      throw new IllegalArgumentException("maxTotalBytes must be >= 1: " + maxTotalBytes);
    }
    if (maxParts < 1) {
      throw new IllegalArgumentException("maxParts must be >= 1: " + maxParts);
    }
    String boundary = extractBoundary(contentTypeHeader);
    ExposedByteArrayOutputStream body = readBounded(inputStream, maxTotalBytes);
    byte[] delimiter = ("--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
    List<MultipartPart> parts = splitParts(body.rawBuffer(), body.length(), delimiter, maxParts);
    return new MultipartForm(parts);
  }

  private static String extractBoundary(@Nullable String contentType) {
    if (contentType == null
        || !contentType.toLowerCase(Locale.ROOT).contains(MimeTypes.MULTIPART_FORM_DATA)) {
      throw new IllegalArgumentException(
          "Expected Content-Type multipart/form-data with boundary, got: " + contentType);
    }
    for (String segment : contentType.split(";", -1)) {
      String trimmed = segment.trim();
      if (trimmed.toLowerCase(Locale.ROOT).startsWith("boundary=")) {
        String value = trimmed.substring("boundary=".length()).trim();
        if (value.startsWith("\"") && value.endsWith("\"") && value.length() >= 2) {
          value = value.substring(1, value.length() - 1);
        }
        if (!value.isEmpty()) {
          return value;
        }
      }
    }
    throw new IllegalArgumentException(
        "Missing multipart boundary in Content-Type: " + contentType);
  }

  private static ExposedByteArrayOutputStream readBounded(InputStream in, long maxTotalBytes) {
    ExposedByteArrayOutputStream out = new ExposedByteArrayOutputStream(BUFFER_SIZE);
    byte[] buf = new byte[BUFFER_SIZE];
    long total = 0;
    try {
      int n;
      while ((n = in.read(buf)) != -1) {
        total += n;
        if (total > maxTotalBytes) {
          throw new PayloadTooLargeException(
              "Multipart upload exceeds maxBytes limit of " + maxTotalBytes, maxTotalBytes);
        }
        out.write(buf, 0, n);
      }
      return out;
    } catch (IOException e) {
      throw new IllegalArgumentException(
          "Failed to read multipart request stream: " + e.getMessage(), e);
    }
  }

  private static List<MultipartPart> splitParts(
      byte[] body, int bodyLen, byte[] delimiter, int maxParts) {
    List<MultipartPart> parts = new ArrayList<>();
    int[] shiftTable = buildBmhShiftTable(delimiter);
    int pos = bmhIndexOf(body, bodyLen, delimiter, shiftTable, 0);
    if (pos < 0) {
      throw new IllegalArgumentException("Malformed multipart body: boundary not found");
    }
    while (pos >= 0) {
      int afterDelim = pos + delimiter.length;
      if (isClosingBoundary(body, bodyLen, afterDelim)) {
        break;
      }
      int partStart = skipCrlf(body, bodyLen, afterDelim);
      int nextDelim = bmhIndexOf(body, bodyLen, delimiter, shiftTable, partStart);
      if (nextDelim < 0) {
        throw new IllegalArgumentException("Malformed multipart body: unclosed part");
      }
      if (parts.size() >= maxParts) {
        throw new PayloadTooLargeException(
            "Multipart upload exceeds maxParts limit of " + maxParts);
      }
      int partEnd = trimTrailingCrlf(body, partStart, nextDelim);
      parts.add(parsePart(body, partStart, partEnd));
      pos = nextDelim;
    }
    return parts;
  }

  private static MultipartPart parsePart(byte[] body, int start, int end) {
    int headerEnd = findHeaderEnd(body, start, end);
    if (headerEnd < 0) {
      throw new IllegalArgumentException("Malformed multipart part: missing header separator");
    }
    int sepLen = headerSeparatorLength(body, headerEnd);
    String rawHeaders = new String(body, start, headerEnd - start, StandardCharsets.UTF_8);
    PartHeaders headers = parsePartHeaders(rawHeaders);
    byte[] content = Arrays.copyOfRange(body, headerEnd + sepLen, end);
    return new MultipartPart(headers.name(), headers.filename(), headers.contentType(), content);
  }

  private static PartHeaders parsePartHeaders(String rawHeaders) {
    String name = null;
    String filename = null;
    String contentType = null;
    for (String line : rawHeaders.split("\n", -1)) {
      int colon = line.indexOf(':');
      if (colon <= 0) {
        continue;
      }
      String headerName = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
      String headerVal = line.substring(colon + 1).trim();
      if ("content-disposition".equals(headerName)) {
        name = extractDispositionParam(headerVal, "name");
        filename = extractDispositionParam(headerVal, "filename");
      } else if ("content-type".equals(headerName)) {
        contentType = headerVal;
      }
    }
    if (name == null || name.isBlank()) {
      throw new IllegalArgumentException("Multipart part is missing Content-Disposition name");
    }
    return new PartHeaders(name, filename, contentType);
  }

  private static @Nullable String extractDispositionParam(String header, String key) {
    String prefix = key + "=";
    for (String token : header.split(";", -1)) {
      String trimmed = token.trim();
      if (trimmed.toLowerCase(Locale.ROOT).startsWith(prefix)) {
        String val = trimmed.substring(prefix.length()).trim();
        if (val.startsWith("\"") && val.endsWith("\"") && val.length() >= 2) {
          return val.substring(1, val.length() - 1);
        }
        return val;
      }
    }
    return null;
  }

  private static boolean isClosingBoundary(byte[] body, int bodyLen, int idx) {
    return idx + 1 < bodyLen && body[idx] == '-' && body[idx + 1] == '-';
  }

  private static int skipCrlf(byte[] body, int bodyLen, int idx) {
    if (idx + 1 < bodyLen && body[idx] == '\r' && body[idx + 1] == '\n') {
      return idx + 2;
    }
    if (idx < bodyLen && body[idx] == '\n') {
      return idx + 1;
    }
    return idx;
  }

  private static int trimTrailingCrlf(byte[] body, int start, int end) {
    if (end - start >= 2 && body[end - 2] == '\r' && body[end - 1] == '\n') {
      return end - 2;
    }
    if (end - start >= 1 && body[end - 1] == '\n') {
      return end - 1;
    }
    return end;
  }

  private static int findHeaderEnd(byte[] body, int start, int end) {
    for (int i = start; i < end - 1; i++) {
      if (i + 3 < end
          && body[i] == '\r'
          && body[i + 1] == '\n'
          && body[i + 2] == '\r'
          && body[i + 3] == '\n') {
        return i;
      }
      if (body[i] == '\n' && body[i + 1] == '\n') {
        return i;
      }
    }
    return -1;
  }

  private static int headerSeparatorLength(byte[] body, int headerEnd) {
    return body[headerEnd] == '\r' ? 4 : 2;
  }

  private static int[] buildBmhShiftTable(byte[] needle) {
    int[] table = new int[256];
    int m = needle.length;
    Arrays.fill(table, m);
    for (int i = 0; i < m - 1; i++) {
      table[needle[i] & 0xFF] = m - 1 - i;
    }
    return table;
  }

  private static int bmhIndexOf(
      byte[] haystack, int haystackLen, byte[] needle, int[] shiftTable, int fromIndex) {
    int m = needle.length;
    int last = m - 1;
    int i = Math.max(0, fromIndex);
    int limit = haystackLen - m;
    while (i <= limit) {
      int j = last;
      while (j >= 0 && haystack[i + j] == needle[j]) {
        j--;
      }
      if (j < 0) {
        return i;
      }
      i += shiftTable[haystack[i + last] & 0xFF];
    }
    return -1;
  }

  private record PartHeaders(
      String name, @Nullable String filename, @Nullable String contentType) {}
}
