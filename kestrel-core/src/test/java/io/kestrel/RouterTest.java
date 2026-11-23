package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RouterTest {

  @Test
  void get() {
    Router router = new Router();
    router.get("/hello", (req, res) -> {});
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.GET);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/hello");
  }

  @Test
  void post() {
    Router router = new Router();
    router.post("/hello", (req, res) -> {});
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.POST);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/hello");
  }

  @Test
  void put() {
    Router router = new Router();
    router.put("/hello", (req, res) -> {});
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.PUT);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/hello");
  }

  @Test
  void delete() {
    Router router = new Router();
    router.delete("/hello", (req, res) -> {});
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.DELETE);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/hello");
  }

  @Test
  void patch() {
    Router router = new Router();
    router.patch("/hello", (req, res) -> {});
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.PATCH);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/hello");
  }

  @Test
  void simpleGroup() {
    Router router = new Router();
    router.group("/api", r -> r.get("/users", (req, res) -> {}));
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/api/users");
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.GET);
  }

  @Test
  void nestedGroup() {
    Router router = new Router();
    router.group("/api", r -> r.group("/v1", r2 -> r2.get("/users", (req, res) -> {})));
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/api/v1/users");
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.GET);
  }

  @Test
  void groupWithRootPath() {
    Router router = new Router();
    router.group("/api", r -> r.get("/", (req, res) -> {}));
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/api");
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.GET);
  }

  @Test
  void groupWithTrailingSlashInPrefix() {
    Router router = new Router();
    router.group("/api/", r -> r.get("/users", (req, res) -> {}));
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/api/users");
  }

  @Test
  void complexGroup() {
    Router router = new Router();
    router.group(
        "/api",
        r -> {
          r.get("/health", (req, res) -> {}); // /api/health
          r.group(
              "/users",
              r2 -> {
                r2.get("/", (req, res) -> {}); // /api/users
                r2.post("/", (req, res) -> {}); // /api/users
                r2.get("/{id}", (req, res) -> {}); // /api/users/{id}
              });
        });
    assertThat(router.getRoutes()).hasSize(4);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/api/health");
    assertThat(router.getRoutes().get(1).path()).isEqualTo("/api/users");
    assertThat(router.getRoutes().get(1).httpMethod()).isEqualTo(HttpMethod.GET);
    assertThat(router.getRoutes().get(2).path()).isEqualTo("/api/users");
    assertThat(router.getRoutes().get(2).httpMethod()).isEqualTo(HttpMethod.POST);
    assertThat(router.getRoutes().get(3).path()).isEqualTo("/api/users/{id}");
  }

  @Test
  void filter() {
    Router router = new Router();
    KestrelFilter filter = (req, res, chain) -> chain.next();
    router.filter(filter);
    router.get("/test", (req, res) -> {});

    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).filters()).hasSize(1);
    assertThat(router.getRoutes().get(0).filters().get(0)).isSameAs(filter);
  }

  @Test
  void scopedExceptionHandlerAndMapper() {
    Router router = new Router();
    router
        .exception(IllegalArgumentException.class, (ex, req, res) -> res.status(400).send("bad"))
        .exceptionMapper((ex, req, res) -> false);
    router.get("/test", (req, res) -> {});

    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).exceptionMappers()).hasSize(1);
  }
}
