package io.kestrel.testing;

import java.lang.reflect.InvocationTargetException;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.function.Supplier;

import io.kestrel.Kestrel;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.junit.platform.commons.support.AnnotationSupport;

/** The JUnit 5 extension that implements the logic for the @KestrelTest annotation. */
public class KestrelTestExtension
    implements BeforeAllCallback, AfterAllCallback, ParameterResolver {

  private static final ExtensionContext.Namespace NAMESPACE =
      ExtensionContext.Namespace.create(KestrelTestExtension.class);
  private static final String KESTREL_SERVER_KEY = "KESTREL_SERVER";
  private static final String KESTREL_CLIENT_KEY = "KESTREL_CLIENT";

  private final Supplier<Optional<KestrelAppProvider>> providerLoader;

  /** Creates a {@link KestrelTestExtension} using {@link ServiceLoader} discovery. */
  public KestrelTestExtension() {
    this(() -> ServiceLoader.load(KestrelAppProvider.class).findFirst());
  }

  KestrelTestExtension(Supplier<Optional<KestrelAppProvider>> providerLoader) {
    this.providerLoader = Objects.requireNonNull(providerLoader, "providerLoader must not be null");
  }

  @Override
  public void beforeAll(ExtensionContext context) throws Exception {
    Kestrel kestrel = createApp(context);
    kestrel.start(0); // Start on a random port

    context.getStore(NAMESPACE).put(KESTREL_SERVER_KEY, kestrel);
    context.getStore(NAMESPACE).put(KESTREL_CLIENT_KEY, new KestrelClient(kestrel.actualPort()));
  }

  private Kestrel createApp(ExtensionContext context) throws Exception {
    Class<?> testClass = context.getRequiredTestClass();

    // 1. Check for @KestrelApp method
    for (var method : testClass.getDeclaredMethods()) {
      if (method.isAnnotationPresent(KestrelApp.class)) {
        if (!java.lang.reflect.Modifier.isStatic(method.getModifiers())) {
          throw new IllegalStateException("@KestrelApp method must be static: " + method.getName());
        }
        if (!Kestrel.class.isAssignableFrom(method.getReturnType())) {
          throw new IllegalStateException(
              "@KestrelApp method must return a Kestrel instance: " + method.getName());
        }
        method.setAccessible(true);
        return (Kestrel) method.invoke(null);
      }
    }

    // 2. Fallback to KestrelAppProvider
    return getProvider(context).createApp();
  }

  private KestrelAppProvider getProvider(ExtensionContext context) throws Exception {
    Optional<KestrelTest> annotation =
        AnnotationSupport.findAnnotation(context.getElement(), KestrelTest.class);
    if (annotation.isPresent() && annotation.get().provider() != KestrelTest.None.class) {
      try {
        // Use the explicitly defined provider
        Class<? extends KestrelAppProvider> providerClass = annotation.get().provider();
        return providerClass.getDeclaredConstructor().newInstance();
      } catch (InstantiationException
          | IllegalAccessException
          | NoSuchMethodException
          | InvocationTargetException e) {
        throw new IllegalStateException(
            "Failed to instantiate KestrelAppProvider: " + annotation.get().provider().getName(),
            e);
      }
    } else {
      // Fall back to ServiceLoader for implicit providers
      return providerLoader
          .get()
          .orElseThrow(
              () ->
                  new IllegalStateException(
                      "No KestrelAppProvider found. Please specify one in @KestrelTest(provider=...) or register one as a service."));
    }
  }

  @Override
  public void afterAll(ExtensionContext context) {
    var client = context.getStore(NAMESPACE).remove(KESTREL_CLIENT_KEY, KestrelClient.class);
    var kestrel = context.getStore(NAMESPACE).remove(KESTREL_SERVER_KEY, Kestrel.class);
    try {
      if (client != null) {
        client.close();
      }
    } finally {
      if (kestrel != null) {
        kestrel.stop();
      }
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
    return extensionContext.getStore(NAMESPACE).get(KESTREL_CLIENT_KEY, KestrelClient.class);
  }
}
