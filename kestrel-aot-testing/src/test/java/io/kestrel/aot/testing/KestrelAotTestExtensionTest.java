package io.kestrel.aot.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import java.util.Set;

import io.kestrel.Kestrel;
import io.kestrel.KestrelApplication;
import io.kestrel.testing.KestrelClient;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.TestInstance;

@KestrelAotTest(controllers = {Object.class})
class KestrelAotTestExtensionTest {

  interface GreetingService {
    String greet();
  }

  @MockBean GreetingService stubService = () -> "stubbed";

  @Test
  void resolvesMockBeanFieldsAndFiltersControllers(KestrelClient client, TestInfo testInfo) {
    assertThat(testInfo.getTestMethod()).isPresent();
    assertThat(stubService.greet()).isEqualTo("stubbed");
    client.get("/unknown").exchange().expectStatus(404);
  }

  @Test
  void testApplicationCreateAppFiltersAndOverrides() {
    KestrelApplication app = () -> Kestrel.create().build();
    assertThat(app.createApp(Set.of(), Map.of())).isNotNull();
  }

  @Test
  void rejectsUninitializedMockBeanField() {
    class UninitializedMockTest {
      @SuppressWarnings("UnusedVariable")
      @MockBean
      GreetingService missing;
    }
    var ext = new KestrelAotTestExtension();
    var ctx = new FakeAotContext(UninitializedMockTest.class, new UninitializedMockTest());
    assertThatThrownBy(() -> ext.beforeEach(ctx))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("must be initialized");
  }

  @Nested
  @KestrelAotTest
  @TestInstance(TestInstance.Lifecycle.PER_CLASS)
  class PerClassStaticMockTest {

    @MockBean static GreetingService staticStub = () -> "per-class";

    @MockBean GreetingService instanceStub = () -> "instance-in-per-class";

    @Test
    void supportsPerClassAndStaticMocks(KestrelClient client) {
      assertThat(staticStub.greet()).isEqualTo("per-class");
      assertThat(instanceStub.greet()).isEqualTo("instance-in-per-class");
      client.get("/dummy").exchange().expectStatus(200).expectBody().isEqualTo("dummy");
    }
  }

  @org.jspecify.annotations.NullUnmarked
  private static final class FakeAotContext
      implements org.junit.jupiter.api.extension.ExtensionContext {
    private final Class<?> testClass;
    private final Object testInstance;

    private FakeAotContext(Class<?> testClass, Object testInstance) {
      this.testClass = testClass;
      this.testInstance = testInstance;
    }

    @Override
    public java.util.Optional<org.junit.jupiter.api.extension.ExtensionContext> getParent() {
      return java.util.Optional.empty();
    }

    @Override
    public org.junit.jupiter.api.extension.ExtensionContext getRoot() {
      return this;
    }

    @Override
    public String getUniqueId() {
      return "fake-aot";
    }

    @Override
    public String getDisplayName() {
      return "fake-aot";
    }

    @Override
    public Set<String> getTags() {
      return Set.of();
    }

    @Override
    public java.util.Optional<java.lang.reflect.AnnotatedElement> getElement() {
      return java.util.Optional.of(testClass);
    }

    @Override
    public java.util.Optional<Class<?>> getTestClass() {
      return java.util.Optional.of(testClass);
    }

    @Override
    public java.util.List<Class<?>> getEnclosingTestClasses() {
      return java.util.List.of();
    }

    @Override
    public java.util.Optional<TestInstance.Lifecycle> getTestInstanceLifecycle() {
      return java.util.Optional.empty();
    }

    @Override
    public java.util.Optional<Object> getTestInstance() {
      return java.util.Optional.of(testInstance);
    }

    @Override
    public java.util.Optional<org.junit.jupiter.api.extension.TestInstances> getTestInstances() {
      return java.util.Optional.empty();
    }

    @Override
    public java.util.Optional<java.lang.reflect.Method> getTestMethod() {
      return java.util.Optional.empty();
    }

    @Override
    public java.util.Optional<Throwable> getExecutionException() {
      return java.util.Optional.empty();
    }

    @Override
    public java.util.Optional<String> getConfigurationParameter(String key) {
      return java.util.Optional.empty();
    }

    @Override
    public <T> java.util.Optional<T> getConfigurationParameter(
        String key, java.util.function.Function<? super String, ? extends T> transformer) {
      return java.util.Optional.empty();
    }

    @Override
    public void publishReportEntry(Map<String, String> map) {}

    @Override
    public void publishFile(
        String name,
        org.junit.jupiter.api.MediaType mediaType,
        org.junit.jupiter.api.function.ThrowingConsumer<java.nio.file.Path> action) {}

    @Override
    public void publishDirectory(
        String name, org.junit.jupiter.api.function.ThrowingConsumer<java.nio.file.Path> action) {}

    @Override
    public Store getStore(Namespace namespace) {
      return null;
    }

    @Override
    public Store getStore(StoreScope scope, Namespace namespace) {
      return null;
    }

    @Override
    public org.junit.jupiter.api.parallel.ExecutionMode getExecutionMode() {
      return org.junit.jupiter.api.parallel.ExecutionMode.SAME_THREAD;
    }

    @Override
    public org.junit.jupiter.api.extension.ExecutableInvoker getExecutableInvoker() {
      return null;
    }
  }
}
