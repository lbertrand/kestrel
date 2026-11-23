package io.kestrel.example.aot;

import io.kestrel.aot.annotations.ExceptionHandler;
import io.kestrel.aot.annotations.Get;
import io.kestrel.aot.annotations.Path;
import io.kestrel.aot.annotations.PathParam;
import io.kestrel.aot.annotations.QueryParam;

/** Defines "hello" and "query" routes for the AOT example application using annotations. */
@Path("/hello")
public class HelloRoutes {

  /** Controller-scoped override for {@link ProductNotFoundException} within {@code /hello}. */
  @ExceptionHandler(status = 410)
  public String handleScopedNotFound(ProductNotFoundException ex) {
    return "Scoped: " + ex.getMessage();
  }

  @Get
  public String helloWorld() {
    return "Hello, World!";
  }

  @Get("/{name}")
  public String helloName(@PathParam("name") String name) {
    return "Hello, " + name + "!";
  }

  @Get("/nested")
  public String helloNested() {
    return "Hello from a nested route!";
  }

  // This route needs to be at the root level in ExampleApp, so replicate that structure
  // We will simulate it by adding a separate @Path for /query
  @Get("/query")
  public String queryParam(@QueryParam("name") String name) {
    return "Hello, " + (name != null ? name : "stranger") + "!";
  }

  @Get("/scoped-error/{id}")
  public String scopedError(@PathParam("id") long id) {
    throw new ProductNotFoundException(id);
  }
}
