package io.kestrel.aot.core;

import static com.google.testing.compile.CompilationSubject.assertThat;

import javax.tools.JavaFileObject;

import com.google.testing.compile.Compilation;
import com.google.testing.compile.Compiler;
import com.google.testing.compile.JavaFileObjects;
import org.junit.jupiter.api.Test;

class RouteValidationTest {

  private static Compilation compile(JavaFileObject... files) {
    return Compiler.javac().withProcessors(new KestrelAotProcessor()).compile(files);
  }

  @Test
  void rejectsDuplicateRoutesAcrossAndWithinControllers() {
    Compilation sameController =
        compile(
            JavaFileObjects.forSourceString(
                "com.example.DupController",
                """
                package com.example;
                import io.kestrel.aot.annotations.Get;
                import io.kestrel.aot.annotations.Path;
                import io.kestrel.aot.annotations.PathParam;
                @Path("/users/")
                public class DupController {
                  @Get("/{id}/") public String one(@PathParam("id") long id) { return ""; }
                  @Get("//{userId}") public String two(@PathParam("userId") long userId) { return ""; }
                }
                """));
    assertThat(sameController).failed();
    assertThat(sameController).hadErrorContaining("Duplicate route 'GET /users/{*}'");

    Compilation crossController =
        compile(
            JavaFileObjects.forSourceString(
                "com.example.FirstRoutes",
                """
                package com.example;
                import io.kestrel.aot.annotations.Get;
                import io.kestrel.aot.annotations.Path;
                @Path("")
                public class FirstRoutes {
                  @Get("/") public String root() { return "a"; }
                }
                """),
            JavaFileObjects.forSourceString(
                "com.example.SecondRoutes",
                """
                package com.example;
                import io.kestrel.aot.annotations.Get;
                import io.kestrel.aot.annotations.Path;
                @Path("/")
                public class SecondRoutes {
                  @Get("") public String index() { return "b"; }
                }
                """));
    assertThat(crossController).failed();
    assertThat(crossController)
        .hadErrorContaining("Duplicate route 'GET /' (already declared by FirstRoutes#root)");
  }

  @Test
  void allowsDistinctVerbsAndStaticVsDynamicRoutes() {
    Compilation distinct =
        compile(
            JavaFileObjects.forSourceString(
                "com.example.ValidRoutes",
                """
                package com.example;
                import io.kestrel.aot.annotations.*;
                @Path("/items")
                public class ValidRoutes {
                  @Get("/me") public String me() { return "me"; }
                  @Get("/{id}") public String byId(@PathParam("id") long id) { return "" + id; }
                  @Post("/{id}") public String update(@PathParam("id") long id, @Body String body) {
                    return body;
                  }
                  @Put("/{id}") public String put(@PathParam("id") long id, @Body String body) {
                    return body;
                  }
                  @Patch("/{id}") public String patch(@PathParam("id") long id, @Body String body) {
                    return body;
                  }
                }
                """));
    assertThat(distinct).succeeded();
  }

  @Test
  void rejectsMultipleHttpVerbsBodyOnGetAndMultipleBodies() {
    Compilation multiVerb =
        compile(
            JavaFileObjects.forSourceString(
                "com.example.MultiVerbRoutes",
                """
                package com.example;
                import io.kestrel.aot.annotations.Get;
                import io.kestrel.aot.annotations.Path;
                import io.kestrel.aot.annotations.Post;
                @Path("/multi")
                public class MultiVerbRoutes {
                  @Get @Post public String both() { return "no"; }
                }
                """));
    assertThat(multiVerb).failed();
    assertThat(multiVerb).hadErrorContaining("must not declare multiple HTTP verb annotations");

    Compilation bodyOnGet =
        compile(
            JavaFileObjects.forSourceString(
                "com.example.BodyOnGetRoutes",
                """
                package com.example;
                import io.kestrel.aot.annotations.Body;
                import io.kestrel.aot.annotations.Get;
                import io.kestrel.aot.annotations.Path;
                @Path("/bad-get")
                public class BodyOnGetRoutes {
                  @Get public String read(@Body String payload) { return payload; }
                }
                """));
    assertThat(bodyOnGet).failed();
    assertThat(bodyOnGet).hadErrorContaining("@Body is not supported on @Get handler");

    Compilation multiBody =
        compile(
            JavaFileObjects.forSourceString(
                "com.example.MultiBodyRoutes",
                """
                package com.example;
                import io.kestrel.aot.annotations.Body;
                import io.kestrel.aot.annotations.Path;
                import io.kestrel.aot.annotations.Post;
                @Path("/multi-body")
                public class MultiBodyRoutes {
                  @Post public String create(@Body String a, @Body String b) { return a + b; }
                }
                """));
    assertThat(multiBody).failed();
    assertThat(multiBody).hadErrorContaining("cannot declare multiple @Body parameters");
  }
}
