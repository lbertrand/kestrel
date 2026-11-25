package io.kestrel.example.aot;

import java.util.Optional;

import io.kestrel.KestrelRequest;
import io.kestrel.aot.annotations.CookieParam;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.HeaderParam;
import io.kestrel.aot.annotations.Path;

/** Demonstrates {@link HeaderParam}, {@link CookieParam}, and {@link KestrelRequest} metadata. */
@Path("/inspect")
public class InspectRoutes {

  @Get
  public String inspect(
      KestrelRequest request,
      @HeaderParam("X-Client") Optional<String> client,
      @CookieParam("session") Optional<String> session) {
    return request.method()
        + ":"
        + request.path()
        + ":"
        + client.orElse("unknown")
        + ":"
        + session.orElse("none");
  }
}
