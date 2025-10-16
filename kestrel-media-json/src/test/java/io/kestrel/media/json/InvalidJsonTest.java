package io.kestrel.media.json;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import io.kestrel.http.KestrelHeaders;

import org.junit.jupiter.api.Test;

class InvalidJsonTest {

  @Test
  void testMalformedJson() {
    JsonMediaSupport support = new JsonMediaSupport();
    KestrelHeaders headers = mock(KestrelHeaders.class);

    String invalidJson = "{ \"name\": \"broken"; // Missing closing brace/quote
    InputStream in = new ByteArrayInputStream(invalidJson.getBytes(StandardCharsets.UTF_8));

    // Should throw an exception (Jakarta JSON-B Exception)
    assertThrows(Exception.class, () -> support.read(in, SimplePojo.class, headers));
  }

  @Test
  void testEmptyBody() {
    JsonMediaSupport support = new JsonMediaSupport();
    KestrelHeaders headers = mock(KestrelHeaders.class);

    InputStream in = new ByteArrayInputStream(new byte[0]);

    // JSON-B typically throws on empty stream if an object is expected
    assertThrows(Exception.class, () -> support.read(in, SimplePojo.class, headers));
  }

  public static class SimplePojo {
    public String name;
  }
}
