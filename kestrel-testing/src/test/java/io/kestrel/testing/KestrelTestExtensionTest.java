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

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Parameter;
import java.util.Optional;
import java.util.ServiceLoader;

import io.kestrel.Kestrel;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.MockitoAnnotations;

@org.jspecify.annotations.NullUnmarked
class KestrelTestExtensionTest {

  private KestrelTestExtension extension;

  @Mock private ExtensionContext context;

  @Mock private ExtensionContext.Store store;

  @Mock private Kestrel kestrel;

  @Mock private KestrelAppProvider appProvider;

  @BeforeEach
  void setUp() {
    MockitoAnnotations.openMocks(this);
    extension = new KestrelTestExtension();

    when(context.getStore(any(ExtensionContext.Namespace.class))).thenReturn(store);
    org.mockito.Mockito.doReturn(Object.class).when(context).getRequiredTestClass();
    when(appProvider.createApp()).thenReturn(kestrel);
    when(kestrel.actualPort()).thenReturn(8080);
  }

  @Test
  void beforeAll_shouldStartKestrelAndProvideClient() throws Exception {
    try (@SuppressWarnings("rawtypes")
        MockedStatic<ServiceLoader> mockedServiceLoader = mockStatic(ServiceLoader.class)) {
      ServiceLoader<KestrelAppProvider> mockAppProviderLoader = mock();
      when(mockAppProviderLoader.findFirst()).thenReturn(Optional.of(appProvider));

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
    try (@SuppressWarnings("rawtypes")
        MockedStatic<ServiceLoader> mockedServiceLoader = mockStatic(ServiceLoader.class)) {
      ServiceLoader<KestrelAppProvider> mockAppProviderLoader = mock();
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
      @SuppressWarnings("UnusedMethod")
      @KestrelApp
      Kestrel setup() {
        return null;
      }
    }
    org.mockito.Mockito.doReturn(InvalidTest.class).when(context).getRequiredTestClass();

    assertThatIllegalStateException()
        .isThrownBy(() -> extension.beforeAll(context))
        .withMessageContaining("must be static");
  }

  @Test
  void shouldThrowIfKestrelAppMethodReturnsWrongType() {
    class InvalidTest {
      @SuppressWarnings("UnusedMethod")
      @KestrelApp
      static String setup() {
        return "";
      }
    }
    org.mockito.Mockito.doReturn(InvalidTest.class).when(context).getRequiredTestClass();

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

      @SuppressWarnings("UnusedMethod")
      @KestrelApp
      static Kestrel setup() {
        return lastInstance;
      }
    }
    ValidTest.lastInstance = mockKestrel;
    org.mockito.Mockito.doReturn(ValidTest.class).when(context).getRequiredTestClass();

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
    org.mockito.Mockito.doReturn(ExplicitProviderTest.class).when(context).getRequiredTestClass();

    extension.beforeAll(context);

    verify(mockKestrel).start(0);
  }

  @Test
  void shouldStartKestrelFromMetaAnnotatedKestrelTest() throws Exception {
    Kestrel mockKestrel = mock(Kestrel.class);
    when(mockKestrel.actualPort()).thenReturn(6789);
    TestProvider.lastKestrel = mockKestrel;

    @ComposedKestrelTest
    class MetaAnnotatedTest {}

    when(context.getElement()).thenReturn(Optional.of(MetaAnnotatedTest.class));
    org.mockito.Mockito.doReturn(MetaAnnotatedTest.class).when(context).getRequiredTestClass();

    extension.beforeAll(context);

    verify(mockKestrel).start(0);
  }

  @Retention(RetentionPolicy.RUNTIME)
  @Target(ElementType.TYPE)
  @KestrelTest(provider = TestProvider.class)
  private @interface ComposedKestrelTest {}

  @Test
  void shouldThrowIfProviderCannotBeInstantiated() {
    @KestrelTest(provider = PrivateProvider.class)
    class FailingTest {}

    when(context.getElement()).thenReturn(Optional.of(FailingTest.class));
    org.mockito.Mockito.doReturn(FailingTest.class).when(context).getRequiredTestClass();

    assertThatIllegalStateException()
        .isThrownBy(() -> extension.beforeAll(context))
        .withMessageContaining("Failed to instantiate KestrelAppProvider");
  }

  private static final class PrivateProvider implements KestrelAppProvider {
    private PrivateProvider() {}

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
              Parameter param = mock(Parameter.class);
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
              Parameter param = mock(Parameter.class);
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
