package io.kestrel.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Optional;

import io.kestrel.Kestrel;
import io.kestrel.testing.TestingFakes.FakeExtensionContext;
import io.kestrel.testing.TestingFakes.FakeKestrel;
import io.kestrel.testing.TestingFakes.FakeParameterContext;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

@org.jspecify.annotations.NullUnmarked
class KestrelTestExtensionTest {

  private KestrelTestExtension extension;
  private FakeExtensionContext context;
  private FakeKestrel kestrel;

  @BeforeEach
  void setUp() {
    kestrel = new FakeKestrel(8080);
    extension = new KestrelTestExtension(() -> Optional.of(() -> kestrel));
    context = new FakeExtensionContext().testClass(Object.class);
  }

  @Test
  void beforeAll_shouldStartKestrelAndProvideClient() throws Exception {
    extension.beforeAll(context);

    assertThat(kestrel.startCalls()).isEqualTo(1);
    assertThat(context.store().get("KESTREL_SERVER")).isSameAs(kestrel);
    assertThat(context.store().get("KESTREL_CLIENT")).isInstanceOf(KestrelClient.class);
  }

  @Test
  void beforeAll_shouldThrowExceptionIfNoAppProviderFound() {
    KestrelTestExtension emptyLoaderExt = new KestrelTestExtension(Optional::empty);
    assertThatIllegalStateException()
        .isThrownBy(() -> emptyLoaderExt.beforeAll(context))
        .withMessageContaining("No KestrelAppProvider found");
  }

  @Test
  void afterAll_shouldStopKestrelServer() {
    context.store().put("KESTREL_SERVER", kestrel);
    extension.afterAll(context);
    assertThat(kestrel.stopCalls()).isEqualTo(1);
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
    context.testClass(InvalidTest.class);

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
    context.testClass(InvalidTest.class);

    assertThatIllegalStateException()
        .isThrownBy(() -> extension.beforeAll(context))
        .withMessageContaining("must return a Kestrel instance");
  }

  @Test
  void shouldStartKestrelFromAppMethod() throws Exception {
    FakeKestrel fake = new FakeKestrel(1234);

    class ValidTest {
      static Kestrel lastInstance;

      @SuppressWarnings("UnusedMethod")
      @KestrelApp
      static Kestrel setup() {
        return lastInstance;
      }
    }
    ValidTest.lastInstance = fake;
    context.testClass(ValidTest.class);

    extension.beforeAll(context);

    assertThat(fake.startCalls()).isEqualTo(1);
    assertThat(context.store().get("KESTREL_SERVER")).isSameAs(fake);
  }

  @Test
  void shouldStartKestrelFromExplicitProvider() throws Exception {
    FakeKestrel fake = new FakeKestrel(5678);
    TestProvider.lastKestrel = fake;

    @KestrelTest(provider = TestProvider.class)
    class ExplicitProviderTest {}

    context.testClass(ExplicitProviderTest.class);

    extension.beforeAll(context);

    assertThat(fake.startCalls()).isEqualTo(1);
  }

  @Test
  void shouldStartKestrelFromMetaAnnotatedKestrelTest() throws Exception {
    FakeKestrel fake = new FakeKestrel(6789);
    TestProvider.lastKestrel = fake;

    @ComposedKestrelTest
    class MetaAnnotatedTest {}

    context.testClass(MetaAnnotatedTest.class);

    extension.beforeAll(context);

    assertThat(fake.startCalls()).isEqualTo(1);
  }

  @Retention(RetentionPolicy.RUNTIME)
  @Target(ElementType.TYPE)
  @KestrelTest(provider = TestProvider.class)
  private @interface ComposedKestrelTest {}

  @Test
  void shouldThrowIfProviderCannotBeInstantiated() {
    @KestrelTest(provider = PrivateProvider.class)
    class FailingTest {}

    context.testClass(FailingTest.class);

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

  @SuppressWarnings({"UnusedMethod", "UnusedVariable"})
  private static void paramHolder(KestrelClient client, String other) {}

  @Test
  void supportsParameter_shouldReturnTrueForKestrelClientAndFalseOtherwise() throws Exception {
    var params =
        KestrelTestExtensionTest.class
            .getDeclaredMethod("paramHolder", KestrelClient.class, String.class)
            .getParameters();
    assertThat(extension.supportsParameter(new FakeParameterContext(params[0]), context)).isTrue();
    assertThat(extension.supportsParameter(new FakeParameterContext(params[1]), context)).isFalse();
  }

  @Test
  void resolveParameter_shouldReturnKestrelClient() throws Exception {
    KestrelClient client = new KestrelClient(8080);
    context.store().put("KESTREL_CLIENT", client);

    var param =
        KestrelTestExtensionTest.class.getDeclaredMethod(
                "paramHolder", KestrelClient.class, String.class)
            .getParameters()[0];
    assertThat(extension.resolveParameter(new FakeParameterContext(param), context))
        .isSameAs(client);
  }
}
