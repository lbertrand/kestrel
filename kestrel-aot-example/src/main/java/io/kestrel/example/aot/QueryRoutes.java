package io.kestrel.example.aot;

import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.QueryParam;
import io.kestrel.aot.annotations.Value;

/** Defines "query" and "config" routes for the AOT example application using annotations. */
public class QueryRoutes {

  @Get("/query")
  public String queryParam(@QueryParam("name") String name) {
    return "Hello, " + (name != null ? name : "stranger") + "!";
  }

  @Get("/config-test")
  public String configTest(@Value("app.message") String message) {
    return "Hello from " + message + "!";
  }

  // TEMPORARY FAULTY METHOD FOR VALIDATION TEST
  @Get("/faulty/{id}")
  public String getFaultyPath(@PathParam("id") String id) {
    return "This should not compile!";
  }

  // END TEMPORARY FAULTY METHOD

  @Path("/grouped-api")
  public static class GroupedApiRoutes {
    @Get("/status")
    public String getGroupedApiStatus() {
      return "Grouped API Status: OK";
    }
  }
}
