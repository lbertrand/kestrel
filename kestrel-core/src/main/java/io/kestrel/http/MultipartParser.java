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
  private static final int MAX_PART_HEADER_BYTES = 65_536;
  private static final int MAX_ARRAY_BYTES = Integer.MAX_VALUE - 8;

  private MultipartParser() {}

  static MultipartForm parse(
      @Nullable String contentTypeHeader,
      InputStream inputStream,
      long maxTotalBytes,
      int maxParts) {
    Objects.requireNonNull(inputStream, "inputStream must not be null");
    if (maxTotalBytes < 1 || maxTotalBytes > MAX_ARRAY_BYTES) {
      throw new IllegalArgumentException(
          "maxTotalBytes must be between 1 and " + MAX_ARRAY_BYTES + ": " + maxTotalBytes);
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
    String boundary = extractHeaderParam(contentType, "boundary");
    if (boundary != null && isValidBoundary(boundary)) {
      return boundary;
    }
    throw new IllegalArgumentException(
        "Missing or invalid multipart boundary in Content-Type: " + contentType);
  }

  private static boolean isValidBoundary(String boundary) {
    int len = boundary.length();
    if (len < 1 || len > 70) {
      return false;
    }
    for (int i = 0; i < len; i++) {
      if (!isBoundaryChar(boundary.charAt(i), i == len - 1)) {
        return false;
      }
    }
    return true;
  }

  private static boolean isBoundaryChar(char c, boolean isLast) {
    return (c >= 'a' && c <= 'z')
        || (c >= 'A' && c <= 'Z')
        || (c >= '0' && c <= '9')
        || "'()+_,-./:=?".indexOf(c) >= 0
        || (c == ' ' && !isLast);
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
    int pos = findNextBoundary(body, bodyLen, delimiter, shiftTable, 0);
    if (pos < 0) {
      throw new IllegalArgumentException("Malformed multipart body: boundary not found");
    }
    while (pos >= 0) {
      int afterDelim = pos + delimiter.length;
      if (isClosingBoundary(body, bodyLen, afterDelim)) {
        break;
      }
      int partStart = skipBoundaryLineEnd(body, bodyLen, afterDelim);
      int nextDelim = findNextBoundary(body, bodyLen, delimiter, shiftTable, partStart);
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
    if (headerEnd - start > MAX_PART_HEADER_BYTES) {
      throw new PayloadTooLargeException(
          "Multipart part headers exceed maximum size of " + MAX_PART_HEADER_BYTES + " bytes");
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
    return extractHeaderParam(header, key);
  }

  private static @Nullable String extractHeaderParam(String header, String key) {
    String prefix = key.toLowerCase(Locale.ROOT) + "=";
    int len = header.length();
    int i = 0;
    while (i < len) {
      int segEnd = findUnquotedSemicolon(header, i, len);
      String trimmed = header.substring(i, segEnd).trim();
      if (trimmed.toLowerCase(Locale.ROOT).startsWith(prefix)) {
        String val = trimmed.substring(prefix.length()).trim();
        if (val.startsWith("\"") && val.endsWith("\"") && val.length() >= 2) {
          return val.substring(1, val.length() - 1);
        }
        return val;
      }
      i = segEnd + 1;
    }
    return null;
  }

  private static int findUnquotedSemicolon(String s, int start, int len) {
    boolean inQuotes = false;
    for (int i = start; i < len; i++) {
      char c = s.charAt(i);
      if (c == '"' && (i == start || s.charAt(i - 1) != '\\')) {
        inQuotes = !inQuotes;
      } else if (c == ';' && !inQuotes) {
        return i;
      }
    }
    return len;
  }

  private static int findNextBoundary(
      byte[] body, int bodyLen, byte[] delimiter, int[] shiftTable, int fromIndex) {
    int searchFrom = Math.max(0, fromIndex);
    while (searchFrom <= bodyLen - delimiter.length) {
      int idx = bmhIndexOf(body, bodyLen, delimiter, shiftTable, searchFrom);
      if (idx < 0) {
        return -1;
      }
      boolean atLineStart = idx == 0 || body[idx - 1] == '\n';
      if (atLineStart && isValidBoundarySuffix(body, bodyLen, idx + delimiter.length)) {
        return idx;
      }
      searchFrom = idx + 1;
    }
    return -1;
  }

  private static boolean isValidBoundarySuffix(byte[] body, int bodyLen, int afterDelim) {
    if (isClosingBoundary(body, bodyLen, afterDelim)) {
      return true;
    }
    int idx = afterDelim;
    while (idx < bodyLen && (body[idx] == ' ' || body[idx] == '\t')) {
      idx++;
    }
    return (idx + 1 < bodyLen && body[idx] == '\r' && body[idx + 1] == '\n')
        || (idx < bodyLen && body[idx] == '\n');
  }

  private static int skipBoundaryLineEnd(byte[] body, int bodyLen, int afterDelim) {
    int idx = afterDelim;
    while (idx < bodyLen && (body[idx] == ' ' || body[idx] == '\t')) {
      idx++;
    }
    return skipCrlf(body, bodyLen, idx);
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
