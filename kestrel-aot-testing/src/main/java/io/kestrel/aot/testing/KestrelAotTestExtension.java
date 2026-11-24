package io.kestrel.aot.testing;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.kestrel.Kestrel;
import io.kestrel.testing.KestrelClient;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.junit.platform.commons.support.AnnotationSupport;

/**
 * JUnit 5 extension backing {@link KestrelAotTest}, supporting selective controller loading via
 * {@link KestrelAotTest#controllers()} and field-level {@link MockBean} overrides.
 */
public class KestrelAotTestExtension
    implements BeforeAllCallback,
        AfterAllCallback,
        BeforeEachCallback,
        AfterEachCallback,
        ParameterResolver {

  private static final ExtensionContext.Namespace NAMESPACE =
      ExtensionContext.Namespace.create(KestrelAotTestExtension.class);
  private static final String SERVER_KEY = "KESTREL_AOT_SERVER";
  private static final String CLIENT_KEY = "KESTREL_AOT_CLIENT";

  @Override
  public void beforeAll(ExtensionContext context) throws Exception {
    if (usesPerTestServer(context)) {
      return;
    }
    startServer(context, collectOverrides(context.getRequiredTestClass(), null));
  }

  @Override
  public void afterAll(ExtensionContext context) {
    if (!usesPerTestServer(context)) {
      stopServer(context);
    }
  }

  @Override
  public void beforeEach(ExtensionContext context) throws Exception {
    if (!usesPerTestServer(context)) {
      return;
    }
    Object testInstance = context.getRequiredTestInstance();
    startServer(context, collectOverrides(context.getRequiredTestClass(), testInstance));
  }

  @Override
  public void afterEach(ExtensionContext context) {
    if (usesPerTestServer(context)) {
      stopServer(context);
    }
  }

  @Override
  public boolean supportsParameter(
      ParameterContext parameterContext, ExtensionContext extensionContext) {
    return parameterContext.getParameter().getType().equals(KestrelClient.class);
  }

  @Override
  public @Nullable Object resolveParameter(
      ParameterContext parameterContext, ExtensionContext extensionContext) {
    return extensionContext.getStore(NAMESPACE).get(CLIENT_KEY, KestrelClient.class);
  }

  private void startServer(ExtensionContext context, Map<Class<?>, Object> overrides) {
    Set<Class<?>> controllers = resolveControllers(context);
    Kestrel kestrel = new AotAppProvider().createApp(controllers, overrides);
    kestrel.start(0);
    context.getStore(NAMESPACE).put(SERVER_KEY, kestrel);
    context.getStore(NAMESPACE).put(CLIENT_KEY, new KestrelClient(kestrel.actualPort()));
  }

  private void stopServer(ExtensionContext context) {
    Kestrel kestrel = context.getStore(NAMESPACE).remove(SERVER_KEY, Kestrel.class);
    context.getStore(NAMESPACE).remove(CLIENT_KEY, KestrelClient.class);
    if (kestrel != null) {
      kestrel.stop();
    }
  }

  private static boolean usesPerTestServer(ExtensionContext context) {
    Optional<TestInstance.Lifecycle> lifecycle = context.getTestInstanceLifecycle();
    if (lifecycle.isPresent() && lifecycle.get() == TestInstance.Lifecycle.PER_CLASS) {
      return false;
    }
    for (Field field : context.getRequiredTestClass().getDeclaredFields()) {
      if (field.isAnnotationPresent(MockBean.class) && !Modifier.isStatic(field.getModifiers())) {
        return true;
      }
    }
    return false;
  }

  private static Set<Class<?>> resolveControllers(ExtensionContext context) {
    Optional<KestrelAotTest> annotation =
        AnnotationSupport.findAnnotation(context.getRequiredTestClass(), KestrelAotTest.class);
    if (annotation.isEmpty()) {
      return Set.of();
    }
    return Set.of(annotation.get().controllers());
  }

  private static Map<Class<?>, Object> collectOverrides(
      Class<?> testClass, @Nullable Object testInstance) throws IllegalAccessException {
    Map<Class<?>, Object> overrides = new LinkedHashMap<>();
    for (Field field : testClass.getDeclaredFields()) {
      if (!field.isAnnotationPresent(MockBean.class)) {
        continue;
      }
      boolean isStatic = Modifier.isStatic(field.getModifiers());
      if (!isStatic && testInstance == null) {
        continue;
      }
      field.setAccessible(true);
      Object target = isStatic ? null : testInstance;
      Object value = field.get(target);
      if (value == null) {
        value = createMockitoMock(field);
        field.set(target, value);
      }
      overrides.put(field.getType(), value);
    }
    return overrides;
  }

  private static Object createMockitoMock(Field field) {
    try {
      Class<?> mockito = Class.forName("org.mockito.Mockito");
      Method mockMethod = mockito.getMethod("mock", Class.class);
      return mockMethod.invoke(null, field.getType());
    } catch (ClassNotFoundException e) {
      throw new IllegalStateException(
          "@MockBean field '"
              + field.getName()
              + "' is null and Mockito is not on the test classpath. "
              + "Initialize the field with a fake/stub or add mockito-core to test dependencies.",
          e);
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException(
          "Failed to create Mockito mock for @MockBean field '" + field.getName() + "'", e);
    }
  }
}
