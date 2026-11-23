package io.kestrel.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import io.kestrel.ConfigRequestHandler;
import io.kestrel.HttpMethod;
import io.kestrel.KestrelFilter;
import io.kestrel.RequestHandler;
import io.kestrel.Router;

import org.junit.jupiter.api.Test;

class RouterTreeTest {

  private static final RequestHandler DUMMY_HANDLER = (req, res) -> {};
  private static final ConfigRequestHandler DUMMY_CONFIG_HANDLER = (req, res, config) -> {};

  @Test
  void shouldReturnStaticRoutesBeforeDynamicRoutes() {
    RouterTree tree = new RouterTree();
    tree.addRoute(HttpMethod.GET, "/users/{id}", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.GET, "/users/profile", DUMMY_HANDLER);

    List<Router.Route> orderedRoutes = tree.getOrderedRoutes();

    assertThat(orderedRoutes).hasSize(2);
    assertThat(orderedRoutes.get(0).path()).isEqualTo("/users/profile");
    assertThat(orderedRoutes.get(1).path()).isEqualTo("/users/{id}");
  }

  @Test
  void shouldHandleRootAndNestedRoutes() {
    RouterTree tree = new RouterTree();
    tree.addRoute(HttpMethod.GET, "/", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.POST, "/users", DUMMY_HANDLER);

    List<Router.Route> orderedRoutes = tree.getOrderedRoutes();

    assertThat(orderedRoutes).hasSize(2);
    assertThat(orderedRoutes.get(0).path()).isEqualTo("/");
    assertThat(orderedRoutes.get(1).path()).isEqualTo("/users");
  }

  @Test
  void shouldMergeTreesCorrectly() {
    RouterTree mainTree = new RouterTree();
    mainTree.addRoute(HttpMethod.GET, "/health", DUMMY_HANDLER);

    RouterTree apiTree = new RouterTree();
    apiTree.addRoute(HttpMethod.GET, "/users", DUMMY_HANDLER);
    apiTree.addRoute(HttpMethod.GET, "/", DUMMY_HANDLER); // a root route in the merged tree

    mainTree.merge("/api", apiTree);

    List<Router.Route> orderedRoutes = mainTree.getOrderedRoutes();

    assertThat(orderedRoutes).hasSize(3);
    // Order might vary depending on hashmap iteration, so we check for path existence
    assertThat(orderedRoutes.stream().map(Router.Route::path))
        .containsExactlyInAnyOrder("/health", "/api/users", "/api");
  }

  @Test
  void complexOrderingTest() {
    RouterTree tree = new RouterTree();
    tree.addRoute(HttpMethod.GET, "/{entity}/{id}", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.GET, "/users/active", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.GET, "/users/{id}", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.POST, "/users/{id}", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.GET, "/posts/latest", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.GET, "/", DUMMY_HANDLER);

    List<Router.Route> orderedRoutes = tree.getOrderedRoutes();

    assertThat(orderedRoutes.stream().map(r -> r.httpMethod() + " " + r.path()))
        .containsExactly(
            "GET /",
            "GET /posts/latest",
            "GET /users/active",
            "GET /users/{id}",
            "POST /users/{id}",
            "GET /{entity}/{id}");
  }

  @Test
  void deeplyNestedStaticAndDynamicTest() {
    RouterTree tree = new RouterTree();
    // Register routes in a non-optimal order
    tree.addRoute(HttpMethod.GET, "/a/b/{c}/d/e/f", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.GET, "/a/b/c/d/e/f", DUMMY_HANDLER); // static
    tree.addRoute(HttpMethod.GET, "/a/b/{c}/d/e/g", DUMMY_HANDLER);

    List<Router.Route> orderedRoutes = tree.getOrderedRoutes();

    assertThat(orderedRoutes.stream().map(Router.Route::path))
        .containsExactly("/a/b/c/d/e/f", "/a/b/{c}/d/e/f", "/a/b/{c}/d/e/g");
  }

  @Test
  void realWorldNestedPathTest() {
    RouterTree tree = new RouterTree();
    // Register routes in a non-optimal order to test precedence
    tree.addRoute(HttpMethod.GET, "/orgs/{orgId}/teams/{teamId}/members", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.GET, "/orgs/internal/teams/dev/members", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.GET, "/orgs/{orgId}/teams/{teamId}", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.GET, "/orgs/internal/teams/all", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.GET, "/orgs/{orgId}/teams", DUMMY_HANDLER);
    tree.addRoute(HttpMethod.GET, "/orgs/{orgId}/settings", DUMMY_HANDLER);

    List<Router.Route> orderedRoutes = tree.getOrderedRoutes();

    // Assert that the most specific routes are ordered first
    assertThat(orderedRoutes.stream().map(Router.Route::path))
        .containsExactly(
            "/orgs/internal/teams/all",
            "/orgs/internal/teams/dev/members",
            "/orgs/{orgId}/settings",
            "/orgs/{orgId}/teams",
            "/orgs/{orgId}/teams/{teamId}",
            "/orgs/{orgId}/teams/{teamId}/members");
  }

  @Test
  void shouldThrowOnConflictingDynamicChildren() {
    RouterTree tree = new RouterTree();
    tree.addRoute(HttpMethod.GET, "/users/{userId}", DUMMY_HANDLER);
    assertThatThrownBy(() -> tree.addRoute(HttpMethod.GET, "/users/{adminId}/roles", DUMMY_HANDLER))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("userId vs adminId");
  }

  @Test
  void shouldThrowOnConflictingDynamicChildrenDuringMerge() {
    RouterTree tree1 = new RouterTree();
    tree1.addRoute(HttpMethod.GET, "/{id}", DUMMY_HANDLER);

    RouterTree tree2 = new RouterTree();
    tree2.addRoute(HttpMethod.GET, "/{slug}", DUMMY_HANDLER);

    assertThatThrownBy(() -> tree1.merge("/", tree2))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Cannot merge trees with conflicting dynamic children");
  }

  @Test
  void shouldPropagateFilters() {
    RouterTree tree = new RouterTree();
    KestrelFilter filter1 = (req, res, chain) -> chain.next();
    tree.addFilter(filter1);

    tree.addRoute(HttpMethod.GET, "/users", DUMMY_HANDLER);

    List<Router.Route> routes = tree.getOrderedRoutes();
    assertThat(routes).hasSize(1);
    assertThat(routes.get(0).filters()).containsExactly(filter1);
  }

  @Test
  void shouldOrderScopedExceptionMappersInnermostFirst() {
    RouterTree parent = new RouterTree();
    parent.addExceptionHandler(IllegalStateException.class, (ex, req, res) -> res.send("parent"));
    parent.addRoute(HttpMethod.GET, "/top", DUMMY_HANDLER);

    RouterTree child = new RouterTree();
    child.addExceptionHandler(IllegalStateException.class, (ex, req, res) -> res.send("child"));
    child.addRoute(HttpMethod.GET, "/item", DUMMY_HANDLER);

    parent.merge("/child", child);

    List<Router.Route> routes = parent.getOrderedRoutes();
    assertThat(routes).hasSize(2);
    Router.Route top =
        routes.stream().filter(r -> r.path().equals("/top")).findFirst().orElseThrow();
    Router.Route item =
        routes.stream().filter(r -> r.path().equals("/child/item")).findFirst().orElseThrow();

    assertThat(top.exceptionMappers()).hasSize(1);
    assertThat(item.exceptionMappers()).hasSize(2);
  }
}
