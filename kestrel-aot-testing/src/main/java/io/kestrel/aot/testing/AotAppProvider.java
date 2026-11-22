package io.kestrel.aot.testing;

import java.util.List;
import java.util.ServiceLoader;

import io.kestrel.ExceptionMapper;
import io.kestrel.Kestrel;
import io.kestrel.KestrelApplication;
import io.kestrel.RouteProvider;
import io.kestrel.testing.KestrelAppProvider;

/**
 * A generic {@link KestrelAppProvider} for running AOT-compiled applications in tests. When an
 * AOT-generated {@link KestrelApplication} is present on the test classpath, it delegates directly
 * to {@link KestrelApplication#createApp()}; otherwise it falls back to discovering generated
 * {@link RouteProvider} and {@link ExceptionMapper} services.
 */
public class AotAppProvider implements KestrelAppProvider {

  @Override
  public Kestrel createApp() {
    List<KestrelApplication> apps =
        ServiceLoader.load(KestrelApplication.class).stream()
            .map(ServiceLoader.Provider::get)
            .toList();
    if (apps.size() == 1) {
      return apps.getFirst().createApp();
    }
    if (apps.size() > 1) {
      throw new IllegalStateException(
          "Multiple KestrelApplication implementations found on test classpath: "
              + apps.stream().map(a -> a.getClass().getName()).toList());
    }

    var builder = Kestrel.create();
    // Discover all generated and explicit route providers and exception mappers
    for (RouteProvider provider : ServiceLoader.load(RouteProvider.class)) {
      builder.routes(provider);
    }
    for (ExceptionMapper mapper : ServiceLoader.load(ExceptionMapper.class)) {
      builder.exceptionMapper(mapper);
    }
    return builder.build();
  }
}
