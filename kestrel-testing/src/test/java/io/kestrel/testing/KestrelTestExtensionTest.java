package io.kestrel.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.ServiceLoader;

import io.kestrel.Kestrel;
import io.kestrel.media.MediaContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.MockitoAnnotations;

class KestrelTestExtensionTest {

  private KestrelTestExtension extension;

  @Mock private ExtensionContext context;

  @Mock private ExtensionContext.Store store;

  @Mock private Kestrel kestrel;

  @Mock private KestrelAppProvider appProvider;

  @Mock private MediaContext mediaContext;

  @BeforeEach
  void setUp() {
    MockitoAnnotations.openMocks(this);
    extension = new KestrelTestExtension();

    when(context.getStore(any(ExtensionContext.Namespace.class))).thenReturn(store);
    when(context.getRequiredTestClass()).thenReturn((Class) Object.class);
    when(appProvider.createApp()).thenReturn(kestrel);
    when(kestrel.actualPort()).thenReturn(8080);
  }

  @Disabled // Disabling this test as requested
  @Test
  void beforeAll_shouldStartKestrelAndProvideClient() throws Exception {
    try (MockedStatic<ServiceLoader> mockedServiceLoader = mockStatic(ServiceLoader.class);
        MockedStatic<MediaContext> mockedMediaContext = mockStatic(MediaContext.class)) {
      ServiceLoader<KestrelAppProvider> mockAppProviderLoader = mock(ServiceLoader.class);

      when(mockAppProviderLoader.findFirst()).thenReturn(Optional.of(appProvider));
      mockedMediaContext.when(MediaContext::create).thenReturn(mediaContext);

      mockedServiceLoader
          .when(() -> ServiceLoader.load(KestrelAppProvider.class))
          .thenReturn(mockAppProviderLoader);

      extension.beforeAll(context);

      verify(kestrel, times(1)).start(0);
      verify(store, times(1)).put(eq("KESTREL_SERVER"), eq(kestrel));
      verify(store, times(1)).put(eq("KESTREL_CLIENT"), any(KestrelClient.class));
    }
  }

  @Test
  void beforeAll_shouldThrowExceptionIfNoAppProviderFound() throws Exception {
    try (MockedStatic<ServiceLoader> mockedServiceLoader = mockStatic(ServiceLoader.class)) {
      ServiceLoader<KestrelAppProvider> mockAppProviderLoader = mock(ServiceLoader.class);
      when(mockAppProviderLoader.findFirst()).thenReturn(Optional.empty());

      mockedServiceLoader
          .when(() -> ServiceLoader.load(KestrelAppProvider.class))
          .thenReturn(mockAppProviderLoader);

      assertThatIllegalStateException()
          .isThrownBy(() -> extension.beforeAll(context))
          .withMessageContaining("No KestrelAppProvider found");
    }
  }

  @Test
  void afterAll_shouldStopKestrelServer() {
    when(store.get("KESTREL_SERVER", Kestrel.class)).thenReturn(kestrel);

    extension.afterAll(context);

    verify(kestrel, times(1)).stop();
  }

  @Test
  void shouldThrowIfKestrelAppMethodIsNotStatic() {
    class InvalidTest {
      @KestrelApp
      Kestrel setup() {
        return null;
      }
    }
    when(context.getRequiredTestClass()).thenReturn((Class) InvalidTest.class);

    assertThatIllegalStateException()
        .isThrownBy(() -> extension.beforeAll(context))
        .withMessageContaining("must be static");
  }

  @Test
  void shouldThrowIfKestrelAppMethodReturnsWrongType() {
    class InvalidTest {
      @KestrelApp
      static String setup() {
        return "";
      }
    }
    when(context.getRequiredTestClass()).thenReturn((Class) InvalidTest.class);

    assertThatIllegalStateException()
        .isThrownBy(() -> extension.beforeAll(context))
        .withMessageContaining("must return a Kestrel instance");
  }

  @Test
  void shouldStartKestrelFromAppMethod() throws Exception {
    Kestrel mockKestrel = mock(Kestrel.class);
    when(mockKestrel.actualPort()).thenReturn(1234);

    class ValidTest {
      static Kestrel lastInstance;

      @KestrelApp
      static Kestrel setup() {
        return lastInstance;
      }
    }
    ValidTest.lastInstance = mockKestrel;
    when(context.getRequiredTestClass()).thenReturn((Class) ValidTest.class);

    extension.beforeAll(context);

    verify(mockKestrel).start(0);
    verify(store).put(eq("KESTREL_SERVER"), eq(mockKestrel));
  }

  @Test
  void shouldStartKestrelFromExplicitProvider() throws Exception {
    Kestrel mockKestrel = mock(Kestrel.class);
    when(mockKestrel.actualPort()).thenReturn(5678);
    TestProvider.lastKestrel = mockKestrel;

    @KestrelTest(provider = TestProvider.class)
    class ExplicitProviderTest {}

    when(context.getElement()).thenReturn(Optional.of(ExplicitProviderTest.class));
    when(context.getRequiredTestClass()).thenReturn((Class) ExplicitProviderTest.class);

    extension.beforeAll(context);

    verify(mockKestrel).start(0);
  }

  @Test
  void shouldThrowIfProviderCannotBeInstantiated() {
    @KestrelTest(provider = PrivateProvider.class)
    class FailingTest {}

    when(context.getElement()).thenReturn(Optional.of(FailingTest.class));
    when(context.getRequiredTestClass()).thenReturn((Class) FailingTest.class);

    assertThatIllegalStateException()
        .isThrownBy(() -> extension.beforeAll(context))
        .withMessageContaining("Failed to instantiate KestrelAppProvider");
  }

  private static final class PrivateProvider implements KestrelAppProvider {
    private PrivateProvider() {} // Private constructor makes instantiation fail via

    // getConstructor().newInstance() if not handled, but usually it's just
    // about access.

    @Override
    public Kestrel createApp() {
      return null;
    }
  }

  public static class TestProvider implements KestrelAppProvider {
    static Kestrel lastKestrel;

    @Override
    public Kestrel createApp() {
      return lastKestrel;
    }
  }

  @Test
  void supportsParameter_shouldReturnTrueForKestrelClient() {
    ParameterContext parameterContext = mock(ParameterContext.class);
    when(parameterContext.getParameter())
        .thenAnswer(
            invocation -> {
              java.lang.reflect.Parameter param = mock(java.lang.reflect.Parameter.class);
              doReturn(KestrelClient.class).when(param).getType();
              return param;
            });

    assertThat(extension.supportsParameter(parameterContext, context)).isTrue();
  }

  @Test
  void supportsParameter_shouldReturnFalseForOtherTypes() {
    ParameterContext parameterContext = mock(ParameterContext.class);
    when(parameterContext.getParameter())
        .thenAnswer(
            invocation -> {
              java.lang.reflect.Parameter param = mock(java.lang.reflect.Parameter.class);
              doReturn(String.class).when(param).getType();
              return param;
            });

    assertThat(extension.supportsParameter(parameterContext, context)).isFalse();
  }

  @Test
  void resolveParameter_shouldReturnKestrelClient() {
    KestrelClient client = mock(KestrelClient.class);
    when(store.get("KESTREL_CLIENT", KestrelClient.class)).thenReturn(client);

    assertThat(extension.resolveParameter(mock(ParameterContext.class), context)).isEqualTo(client);
  }
}
