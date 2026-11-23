package io.kestrel.aot.testing;

import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;

import io.kestrel.ExceptionMapper;
import io.kestrel.Kestrel;
import io.kestrel.KestrelApplication;
import io.kestrel.RouteProvider;
import io.kestrel.testing.KestrelAppProvider;

/**
 * A {@link KestrelAppProvider} for running AOT-compiled applications in tests, supporting optional
 * controller slice filtering and {@link MockBean} overrides.
 */
public class AotAppProvider implements KestrelAppProvider {

  @Override
  public Kestrel createApp() {
    return createApp(Set.of(), Map.of());
  }

  /**
   * Creates an AOT-compiled {@link Kestrel} application with optional controller filtering and bean
   * overrides.
   *
   * @param controllers Controller classes to include (empty loads all).
   * @param overrides Bean overrides keyed by concrete or interface type.
   * @return Configured {@link Kestrel} instance.
   */
  public Kestrel createApp(Set<Class<?>> controllers, Map<Class<?>, Object> overrides) {
    Set<Class<?>> safeControllers = controllers == null ? Set.of() : controllers;
    Map<Class<?>, Object> safeOverrides = overrides == null ? Map.of() : overrides;

    List<KestrelApplication> apps =
        ServiceLoader.load(KestrelApplication.class).stream()
            .map(ServiceLoader.Provider::get)
            .toList();
    if (apps.size() == 1) {
      return safeControllers.isEmpty() && safeOverrides.isEmpty()
          ? apps.getFirst().createApp()
          : apps.getFirst().createApp(safeControllers, safeOverrides);
    }
    if (apps.size() > 1) {
      throw new IllegalStateException(
          "Multiple KestrelApplication implementations found on test classpath: "
              + apps.stream().map(a -> a.getClass().getName()).toList());
    }

    var builder = Kestrel.create();
    for (RouteProvider provider : ServiceLoader.load(RouteProvider.class)) {
      if (matchesControllerFilter(provider, safeControllers)) {
        builder.routes(provider);
      }
    }
    for (ExceptionMapper mapper : ServiceLoader.load(ExceptionMapper.class)) {
      builder.exceptionMapper(mapper);
    }
    return builder.build();
  }

  private static boolean matchesControllerFilter(
      RouteProvider provider, Set<Class<?>> controllers) {
    if (controllers.isEmpty()) {
      return true;
    }
    String providerName = provider.getClass().getName();
    for (Class<?> controller : controllers) {
      if (providerName.equals(controller.getName() + "_RouteProvider")) {
        return true;
      }
    }
    return false;
  }
}
