package io.kestrel;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RouterConfigTest {

  @Test
  void get() {
    Router router = new Router();
    router.get("/hello", (req, res, config) -> {});
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.GET);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/hello");
  }

  @Test
  void post() {
    Router router = new Router();
    router.post("/hello", (req, res, config) -> {});
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.POST);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/hello");
  }

  @Test
  void put() {
    Router router = new Router();
    router.put("/hello", (req, res, config) -> {});
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.PUT);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/hello");
  }

  @Test
  void delete() {
    Router router = new Router();
    router.delete("/hello", (req, res, config) -> {});
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.DELETE);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/hello");
  }

  @Test
  void patch() {
    Router router = new Router();
    router.patch("/hello", (req, res, config) -> {});
    assertThat(router.getRoutes()).hasSize(1);
    assertThat(router.getRoutes().get(0).httpMethod()).isEqualTo(HttpMethod.PATCH);
    assertThat(router.getRoutes().get(0).path()).isEqualTo("/hello");
  }
}
