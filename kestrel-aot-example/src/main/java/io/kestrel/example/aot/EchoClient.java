package io.kestrel.example.aot;

import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.HeaderParam;
import io.kestrel.aot.httpclient.HttpClient;

/** Declarative AOT outbound HTTP client example bound from {@code services.echo.*}. */
@HttpClient(configPrefix = "services.echo")
public interface EchoClient {

  @Get("/inspect")
  String inspect(@HeaderParam("X-Client") String clientName);
}
