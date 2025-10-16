package io.kestrel.helidon;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.argThat;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Optional;

import io.helidon.common.GenericType;
import io.helidon.common.Weighted;
import io.helidon.http.HeaderNames;
import io.helidon.http.Headers;
import io.helidon.http.WritableHeaders;
import io.helidon.http.media.MediaSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class HelidonMediaSupportAdapterTest {

  @Mock private io.kestrel.media.MediaSupport kDelegate;
  private HelidonMediaSupportAdapter adapter;

  @BeforeEach
  void setUp() {
    adapter = new HelidonMediaSupportAdapter(kDelegate);
  }

  @Test
  void testMetadata() {
    when(kDelegate.name()).thenReturn("test-media");
    assertThat(adapter.name()).isEqualTo("test-media");
    assertThat(adapter.type()).isEqualTo("kestrel-adapter");
    assertThat(adapter.weight()).isEqualTo(100.0);
  }

  @Test
  void testWeightedDelegate() {
    interface WeightedMediaSupport extends io.kestrel.media.MediaSupport, Weighted {}
    var weightedDelegate = mock(WeightedMediaSupport.class);
    when(weightedDelegate.weight()).thenReturn(200.0);
    var weightedAdapter = new HelidonMediaSupportAdapter(weightedDelegate);
    assertThat(weightedAdapter.weight()).isEqualTo(200.0);
  }

  @Test
  void testReaderSupport() {
    var type = GenericType.create(String.class);
    var headers = mock(Headers.class);
    when(kDelegate.supports(any(), eq(String.class))).thenReturn(true);

    var response = adapter.reader(type, headers);
    assertThat(response.support()).isEqualTo(MediaSupport.SupportLevel.SUPPORTED);
  }

  @Test
  void testReaderExecution() throws Exception {
    var type = GenericType.create(String.class);
    var headers = mock(Headers.class);
    when(kDelegate.supports(any(), eq(String.class))).thenReturn(true);
    when(kDelegate.read(any(), any(), any())).thenReturn("decoded");

    var response = adapter.reader(type, headers);
    var reader = response.supplier().get();

    // Test 3-arg read
    Object result = reader.read(type, mock(InputStream.class), headers);
    assertThat(result).isEqualTo("decoded");

    // Test 4-arg read
    Object result2 = reader.read(type, mock(InputStream.class), headers, headers);
    assertThat(result2).isEqualTo("decoded");
  }

  @Test
  void testWriterSupport() {
    var type = GenericType.create(String.class);
    var headers = mock(Headers.class);
    var writableHeaders = mock(WritableHeaders.class);
    when(kDelegate.supports(any(), eq(String.class))).thenReturn(true);

    // Test 3-arg writer support
    var response = adapter.writer(type, writableHeaders);
    assertThat(response.support()).isEqualTo(MediaSupport.SupportLevel.COMPATIBLE);
    assertThat(response.supplier().get()).isNotNull();

    // Test 4-arg writer support
    var response2 = adapter.writer(type, headers, writableHeaders);
    assertThat(response2.support()).isEqualTo(MediaSupport.SupportLevel.SUPPORTED);
  }

  @Test
  void testUnsupportedWriter() {
    var type = GenericType.create(String.class);
    var headers = mock(Headers.class);
    var writableHeaders = mock(WritableHeaders.class);
    when(kDelegate.supports(any(), eq(String.class))).thenReturn(false);

    var response = adapter.writer(type, headers, writableHeaders);
    assertThat(response.support()).isEqualTo(MediaSupport.SupportLevel.NOT_SUPPORTED);
  }

  @Test
  void testWriterExecution() throws Exception {
    var type = GenericType.create(String.class);
    var headers = mock(Headers.class);
    var writableHeaders = mock(WritableHeaders.class);
    when(kDelegate.supports(any(), eq(String.class))).thenReturn(true);

    var response = adapter.writer(type, headers, writableHeaders);
    var writer = response.supplier().get();

    // Test 4-arg write
    writer.write(type, "to-write", mock(OutputStream.class), writableHeaders);
    verify(kDelegate, times(1)).write(any(), eq("to-write"), eq(String.class), any());

    // Test 5-arg write
    writer.write(type, "to-write-2", mock(OutputStream.class), headers, writableHeaders);
    verify(kDelegate, times(1)).write(any(), eq("to-write-2"), eq(String.class), any());
  }

  @Test
  void testHeadersAdapter() {
    var helidonHeaders = mock(Headers.class);
    when(helidonHeaders.first(HeaderNames.CONTENT_TYPE))
        .thenReturn(Optional.of("application/json"));
    when(helidonHeaders.contains(HeaderNames.create("X-Custom"))).thenReturn(true);
    when(helidonHeaders.all(eq(HeaderNames.create("X-Multi")), any()))
        .thenReturn(List.of("v1", "v2"));

    var type = GenericType.create(String.class);
    adapter.reader(type, helidonHeaders);

    verify(kDelegate)
        .supports(
            argThat(
                kHeaders -> {
                  assertThat(kHeaders.contentType()).hasValue("application/json");
                  assertThat(kHeaders.contains("X-Custom")).isTrue();
                  assertThat(kHeaders.all("X-Multi")).containsExactly("v1", "v2");
                  return true;
                }),
            eq(String.class));
  }
}
